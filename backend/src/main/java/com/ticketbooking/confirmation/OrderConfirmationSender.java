package com.ticketbooking.confirmation;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The background sender of the Order Confirmation outbox (ADR 0008), run on a schedule by
 * {@link OrderConfirmationSchedule}.
 *
 * <p>It reads rows in transactions of its own, so it only ever sees committed ones: a payment that
 * rolls back leaves nothing to send. Each row is sent in its own transaction, which locks it with
 * {@code skip locked} until its outcome is stored, so two runs never send the same row. A send
 * that fails, whether the mail server refused it or the email could not be written, is retried when due by the Clock, after {@code retry-delay}, then twice as long each
 * time; the fifth failure marks the row Failed, and it is never sent again. If the application
 * stops between a successful send and its commit, the row is sent again on restart: an Order
 * Confirmation is delivered at least once.
 */
@Component
public class OrderConfirmationSender {

    /** Attempts per Order Confirmation before it is marked Failed (ADR 0008). */
    static final int MAX_ATTEMPTS = 5;

    /** The most rows one run sends, so a backlog never holds the scheduler thread for long. */
    private static final int BATCH = 50;

    private static final Logger log = LoggerFactory.getLogger(OrderConfirmationSender.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final JavaMailSender mail;
    private final OrderConfirmationEmail email;
    private final Duration retryDelay;

    OrderConfirmationSender(JdbcClient jdbc, TransactionTemplate transaction, Clock clock, JavaMailSender mail,
                            OrderConfirmationEmail email,
                            @Value("${ticket-booking.order-confirmation.retry-delay}") Duration retryDelay) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
        this.mail = mail;
        this.email = email;
        this.retryDelay = retryDelay;
    }

    /** Sends the committed Order Confirmations that are due by the Clock, up to one batch. */
    public void sendDue() {
        for (int sent = 0; sent < BATCH; sent++) {
            if (!Boolean.TRUE.equals(transaction.execute(status -> sendNext()))) {
                return;
            }
        }
    }

    /** Sends the next due row and stores the outcome; false when no row is due. */
    private boolean sendNext() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Optional<Due> due = jdbc.sql("""
                        select id, order_id, attempts from order_confirmation_outbox
                        where status = 'PENDING' and next_attempt_at <= ?
                        order by next_attempt_at, id limit 1
                        for update skip locked""")
                .param(Timestamp.from(now))
                .query((rs, row) -> new Due(rs.getLong("id"), rs.getLong("order_id"), rs.getInt("attempts") + 1))
                .optional();
        if (due.isEmpty()) {
            return false;
        }
        Due row = due.get();
        try {
            mail.send(email.write(row.order()));
        } catch (RuntimeException e) {
            // A mail failure, or an Order Confirmation that cannot be written: either way the
            // attempt counts, so one bad row is retried and finally Failed instead of blocking
            // the rows behind it.
            failed(row, now, e);
            return true;
        }
        jdbc.sql("update order_confirmation_outbox set status = 'SENT', attempts = ?, sent_at = ? where id = ?")
                .params(row.attempt(), Timestamp.from(now), row.id()).update();
        return true;
    }

    private void failed(Due row, Instant now, RuntimeException e) {
        String error = String.valueOf(e.getMessage());
        if (row.attempt() >= MAX_ATTEMPTS) {
            log.error("Order Confirmation of Order {} failed after {} attempts: {}", row.order(), row.attempt(), error);
            jdbc.sql("update order_confirmation_outbox set status = 'FAILED', attempts = ?, last_error = ? where id = ?")
                    .params(row.attempt(), error, row.id()).update();
            return;
        }
        Instant next = now.plus(retryDelay.multipliedBy(1L << (row.attempt() - 1)));
        log.warn("Order Confirmation of Order {} failed (attempt {} of {}), retrying at {}: {}",
                row.order(), row.attempt(), MAX_ATTEMPTS, next, error);
        jdbc.sql("""
                        update order_confirmation_outbox set attempts = ?, next_attempt_at = ?, last_error = ?
                        where id = ?""")
                .params(row.attempt(), Timestamp.from(next), error, row.id()).update();
    }

    /** A due row; {@code attempt} is the number of the attempt about to be made, from 1. */
    private record Due(long id, long order, int attempt) {
    }
}

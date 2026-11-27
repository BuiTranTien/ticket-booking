package com.ticketbooking.confirmation;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Queues Order Confirmations in the outbox (ADR 0008). {@link OrderConfirmationSender} delivers
 * them once committed, so a mail failure can never touch the payment that queued it.
 */
@Component
public class OrderConfirmations {

    private final JdbcClient jdbc;

    OrderConfirmations(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Queues the one Order Confirmation of {@code order}, due at once, as part of the caller's
     * transaction, which has just made the Order Paid. Queueing it again does nothing: there is
     * at most one per Order.
     */
    public void queue(long order, Instant paidAt) {
        jdbc.sql("""
                        insert into order_confirmation_outbox (order_id, status, created_at, next_attempt_at)
                        values (?, 'PENDING', ?, ?)
                        on conflict (order_id) do nothing""")
                .params(order, Timestamp.from(paidAt), Timestamp.from(paidAt))
                .update();
    }
}

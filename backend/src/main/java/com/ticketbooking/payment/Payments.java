package com.ticketbooking.payment;

import com.ticketbooking.confirmation.OrderConfirmations;
import com.ticketbooking.order.OrderView;
import com.ticketbooking.order.OrderView.OrderStatus;
import com.ticketbooking.order.Orders;
import com.ticketbooking.payment.PaymentAttemptView.AttemptStatus;
import com.ticketbooking.ticket.Tickets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Payment Attempts and their mock gateway outcomes (ADR 0005). An attempt pays a Pending Order's
 * full locked total.
 *
 * <p>Concurrency. Every change first locks the Order's row, so attempts, confirmations and
 * cancellation of one Order are serialised; the Clock is read after that lock is held.
 */
@Component
class Payments {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Orders orders;
    private final Tickets tickets;
    private final OrderConfirmations orderConfirmations;

    Payments(JdbcClient jdbc, TransactionTemplate transaction, Clock clock, Orders orders, Tickets tickets,
             OrderConfirmations orderConfirmations) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
        this.orders = orders;
        this.tickets = tickets;
        this.orderConfirmations = orderConfirmations;
    }

    /** The outcome of a request to start paying an Order. */
    sealed interface Start {

        /** A new Open attempt for the Order's full locked total. */
        record Created(PaymentAttemptView attempt) implements Start {
        }

        /** The Order already has this Open attempt, which is returned so there are never two. */
        record Existing(PaymentAttemptView attempt) implements Start {
        }

        /**
         * {@code order} is paid, expired or cancelled at processing time, so no attempt was
         * created; it is returned in its current state.
         */
        record OrderNotPending(OrderView order) implements Start {
        }

        /** Another Customer's Order or an unknown id. */
        record NotFound() implements Start {
        }
    }

    /**
     * Starts paying the Customer's Pending Order, judged by the Clock after the Order's row is
     * locked. While an attempt is open, that attempt is returned instead of a new one.
     */
    Start start(long customer, long order) {
        return transaction.execute(status -> {
            if (lockOrder(customer, order).isEmpty()) {
                return new Start.NotFound();
            }
            OrderView current = orders.find(customer, order).orElseThrow();
            if (current.status() != OrderStatus.PENDING) {
                return new Start.OrderNotPending(current);
            }
            Optional<Long> open = jdbc.sql("select id from payment_attempt where order_id = ? and status = 'OPEN'")
                    .param(order).query(Long.class).optional();
            if (open.isPresent()) {
                return new Start.Existing(view(customer, open.get()).orElseThrow());
            }
            long attempt = jdbc.sql("""
                            insert into payment_attempt (order_id, status, amount, created_at)
                            values (?, 'OPEN', ?, ?) returning id""")
                    .params(order, current.total(), Timestamp.from(now())).query(Long.class).single();
            return new Start.Created(view(customer, attempt).orElseThrow());
        });
    }

    /** The Customer's own attempt in its current state; empty for another Customer's attempt or an unknown id. */
    Optional<PaymentAttemptView> find(long customer, long attempt) {
        return view(customer, attempt);
    }

    /** A mock gateway outcome chosen by the Customer. */
    enum Outcome {
        SUCCESS,
        FAILURE
    }

    /** The outcome of confirming an attempt. */
    sealed interface Confirmation {

        /** The outcome was recorded; {@code attempt} shows it, with the Tickets it issued if it succeeded. */
        record Settled(PaymentAttemptView attempt) implements Confirmation {
        }

        /**
         * {@code order} had expired or been cancelled when the outcome was processed, so nothing
         * was paid and the attempt is Rejected; both are returned in their current state.
         */
        record Rejected(OrderView order, PaymentAttemptView attempt) implements Confirmation {
        }

        /**
         * The attempt had already been settled with the other outcome, which stands; nothing
         * changed. Both are returned in their current state.
         */
        record Conflict(OrderView order, PaymentAttemptView attempt) implements Confirmation {
        }

        /** Another Customer's attempt or an unknown id. */
        record NotFound() implements Confirmation {
        }
    }

    private static AttemptStatus settledAs(Outcome outcome) {
        return outcome == Outcome.SUCCESS ? AttemptStatus.SUCCEEDED : AttemptStatus.FAILED;
    }

    /**
     * Records the gateway {@code outcome} of the Customer's Open attempt. Success makes the Order
     * Paid, its ShowSeats Sold, issues one Ticket per ShowSeat and queues the Order Confirmation
     * (ADR 0008), all in this one transaction; failure settles only the attempt. An outcome for an
     * Order that has expired or been cancelled is rejected. Repeating the recorded outcome of a
     * settled attempt returns it again without re-checking the deadline; the other outcome is a
     * conflict.
     *
     * <p>Locks the Order's row, then its ShowSeat rows in id order, then the attempt's row, and
     * judges the deadline by the Clock after that.
     */
    Confirmation confirm(long customer, long attempt, Outcome outcome) {
        return transaction.execute(status -> {
            Optional<Long> orderOfAttempt = jdbc.sql("""
                            select pa.order_id from payment_attempt pa join customer_order o on o.id = pa.order_id
                            where pa.id = ? and o.customer_id = ?""")
                    .params(attempt, customer).query(Long.class).optional();
            if (orderOfAttempt.isEmpty()) {
                return new Confirmation.NotFound();
            }
            long order = orderOfAttempt.get();
            lockOrder(customer, order).orElseThrow();
            List<Long> seats = jdbc.sql("""
                            select ss.id from order_show_seat os join show_seat ss on ss.id = os.show_seat_id
                            where os.order_id = ? order by ss.id for no key update of ss""")
                    .param(order).query(Long.class).list();
            AttemptStatus recorded = AttemptStatus.valueOf(jdbc.sql(
                            "select status from payment_attempt where id = ? for no key update")
                    .param(attempt).query(String.class).single());
            OrderView current = orders.find(customer, order).orElseThrow();
            if (recorded != AttemptStatus.OPEN) {
                // A settled attempt never changes, and its result stands whatever the Clock says now.
                PaymentAttemptView settled = view(customer, attempt).orElseThrow();
                if (recorded == AttemptStatus.REJECTED) {
                    return new Confirmation.Rejected(current, settled);
                }
                return recorded == settledAs(outcome)
                        ? new Confirmation.Settled(settled)
                        : new Confirmation.Conflict(current, settled);
            }
            Instant now = current.serverTime();
            if (current.status() != OrderStatus.PENDING) {
                settle(attempt, AttemptStatus.REJECTED, now);
                return new Confirmation.Rejected(current, view(customer, attempt).orElseThrow());
            }
            if (outcome == Outcome.FAILURE) {
                settle(attempt, AttemptStatus.FAILED, now);
                return new Confirmation.Settled(view(customer, attempt).orElseThrow());
            }
            settle(attempt, AttemptStatus.SUCCEEDED, now);
            jdbc.sql("update customer_order set status = 'PAID', paid_at = ? where id = ?")
                    .params(Timestamp.from(now), order).update();
            jdbc.sql("update show_seat set status = 'SOLD' where id = any(?)").param(seats.toArray(Long[]::new)).update();
            tickets.issue(order, now);
            orderConfirmations.queue(order, now);
            return new Confirmation.Settled(view(customer, attempt).orElseThrow());
        });
    }

    private void settle(long attempt, AttemptStatus status, Instant now) {
        jdbc.sql("update payment_attempt set status = ?, settled_at = ? where id = ? and status = 'OPEN'")
                .params(status.name(), Timestamp.from(now), attempt).update();
    }

    private Optional<Long> lockOrder(long customer, long order) {
        return jdbc.sql("select id from customer_order where id = ? and customer_id = ? for no key update")
                .params(order, customer).query(Long.class).optional();
    }

    /** The Clock to the microsecond, which is what PostgreSQL stores, so stored and returned times agree. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private Optional<PaymentAttemptView> view(long customer, long attempt) {
        return jdbc.sql("""
                        select pa.id, pa.status, pa.amount, pa.order_id from payment_attempt pa
                        join customer_order o on o.id = pa.order_id
                        where pa.id = ? and o.customer_id = ?""")
                .params(attempt, customer)
                .query((rs, row) -> {
                    AttemptStatus status = AttemptStatus.valueOf(rs.getString("status"));
                    long order = rs.getLong("order_id");
                    return new PaymentAttemptView(rs.getLong("id"), status, rs.getLong("amount"),
                            orders.find(customer, order).orElseThrow(),
                            status == AttemptStatus.SUCCEEDED ? tickets.ofOrder(order) : List.of());
                })
                .optional();
    }
}

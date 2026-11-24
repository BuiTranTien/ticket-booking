package com.ticketbooking.order;

import com.ticketbooking.catalogue.SeatCategory;
import com.ticketbooking.hold.HoldView;
import com.ticketbooking.hold.HoldView.HoldStatus;
import com.ticketbooking.hold.Holds;
import com.ticketbooking.order.OrderView.OrderStatus;
import com.ticketbooking.order.OrderView.OrderedSeat;
import com.ticketbooking.order.OrderView.ShowRef;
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
 * Orders and checkout (ADR 0004). Checkout turns the Customer's current, unexpired Hold into a
 * Pending Order with the same ShowSeats, the Hold's deadline and the per-seat prices and total
 * locked. Each Hold creates at most one Order.
 *
 * <p>A Pending Order is never expired by a background job: it reserves its ShowSeats while it is
 * Pending and the Clock is before its deadline, so they are free again exactly at the deadline.
 *
 * <p>Concurrency. Checkout locks the Customer's row, then the Hold's row, then the Hold's ShowSeat
 * rows in id order: the same order Hold changes use, so checkout queues behind a replacement or
 * cancellation of the same Hold instead of deadlocking with it. The Clock is read after those
 * locks are held.
 */
@Component
public class Orders {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Holds holds;

    Orders(JdbcClient jdbc, TransactionTemplate transaction, Clock clock, Holds holds) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
        this.holds = holds;
    }

    /** The outcome of a checkout request. */
    sealed interface Checkout {

        /** A new Pending Order was created from the Hold. */
        record Created(OrderView order) implements Checkout {
        }

        /**
         * The Hold had already been checked out into {@code order}, which is returned in its
         * current state, pending, expired or cancelled, so a retry never creates a second Order.
         */
        record Retried(OrderView order) implements Checkout {
        }

        /** {@code hold} is cancelled or expired, so there is nothing to check out; no Order was created. */
        record HoldNotActive(HoldView hold) implements Checkout {
        }

        /** The Hold was changed since the revision the Customer checked out; {@code hold} is its current state. */
        record Stale(HoldView hold) implements Checkout {
        }

        /** Another Customer's Hold or an unknown id. */
        record NotFound() implements Checkout {
        }
    }

    /**
     * Checks out the Customer's Hold made at {@code revision}: its whole reservation becomes a
     * Pending Order with the Hold's deadline, or nothing changes.
     */
    Checkout checkout(long customer, long hold, int revision) {
        return transaction.execute(status -> {
            jdbc.sql("select id from customer where id = ? for no key update").param(customer).query(Long.class).single();
            if (jdbc.sql("select id from hold where id = ? and customer_id = ? for no key update")
                    .params(hold, customer).query(Long.class).optional().isEmpty()) {
                return new Checkout.NotFound();
            }
            Optional<Long> earlier = jdbc.sql("select id from customer_order where hold_id = ?")
                    .param(hold).query(Long.class).optional();
            if (earlier.isPresent()) {
                return new Checkout.Retried(view(customer, earlier.get(), now()).orElseThrow());
            }
            List<Long> seats = jdbc.sql("""
                            select ss.id from hold_show_seat hs join show_seat ss on ss.id = hs.show_seat_id
                            where hs.hold_id = ? order by ss.id for no key update of ss""")
                    .param(hold).query(Long.class).list();
            Instant now = now();
            HoldView current = holds.find(customer, hold).orElseThrow();
            if (current.status() != HoldStatus.ACTIVE) {
                return new Checkout.HoldNotActive(current);
            }
            if (current.revision() != revision) {
                return new Checkout.Stale(current);
            }
            long total = jdbc.sql("select sum(price) from show_seat where id = any(?)")
                    .param(seats.toArray(Long[]::new)).query(Long.class).single();
            long order = jdbc.sql("""
                            insert into customer_order (customer_id, hold_id, status, total, deadline, created_at)
                            select customer_id, id, 'PENDING', ?, deadline, ? from hold where id = ?
                            returning id""")
                    .params(total, Timestamp.from(now), hold).query(Long.class).single();
            jdbc.sql("""
                            insert into order_show_seat (order_id, show_seat_id, price)
                            select ?, id, price from show_seat where id = any(?)""")
                    .params(order, seats.toArray(Long[]::new)).update();
            return new Checkout.Created(view(customer, order, now).orElseThrow());
        });
    }

    /**
     * The Customer's Pending Order before its deadline, if any: the reservation every tab and
     * device resumes once the Hold has been checked out.
     */
    Optional<OrderView> current(long customer) {
        Instant now = now();
        return jdbc.sql("select id from customer_order where customer_id = ? and status = 'PENDING' and deadline > ?")
                .params(customer, Timestamp.from(now))
                .query(Long.class)
                .optional()
                .flatMap(order -> view(customer, order, now));
    }

    /** The Customer's own Order in its current state; empty for another Customer's Order or an unknown id. */
    public Optional<OrderView> find(long customer, long order) {
        return view(customer, order, now());
    }

    /** The outcome of a request to cancel an Order. */
    sealed interface Cancellation {

        /**
         * {@code order} is cancelled, or had already expired or been cancelled and is returned
         * unchanged, so a repeated cancellation is harmless.
         */
        record Cancelled(OrderView order) implements Cancellation {
        }

        /** {@code order} is Paid, which is final, so it was not cancelled; it is returned unchanged. */
        record Paid(OrderView order) implements Cancellation {
        }

        /** Another Customer's Order or an unknown id. */
        record NotFound() implements Cancellation {
        }
    }

    /**
     * Cancels the Customer's Pending Order, releasing its ShowSeats at once and closing any open
     * Payment Attempt as Rejected. A Paid Order is final and is not cancelled; an Expired or
     * Cancelled one is returned unchanged. The deadline is judged after the Order's row and its
     * ShowSeat rows (in id order) are locked: the order a payment confirmation locks them in, so a
     * cancellation and a confirmation of the same Order are serialised and exactly one wins.
     */
    Cancellation cancel(long customer, long order) {
        return transaction.execute(status -> {
            if (jdbc.sql("select id from customer_order where id = ? and customer_id = ? for no key update")
                    .params(order, customer).query(Long.class).optional().isEmpty()) {
                return new Cancellation.NotFound();
            }
            jdbc.sql("""
                            select ss.id from order_show_seat os join show_seat ss on ss.id = os.show_seat_id
                            where os.order_id = ? order by ss.id for no key update of ss""")
                    .param(order).query(Long.class).list();
            Instant now = now();
            OrderView current = view(customer, order, now).orElseThrow();
            if (current.status() == OrderStatus.PAID) {
                return new Cancellation.Paid(current);
            }
            if (current.status() != OrderStatus.PENDING) {
                return new Cancellation.Cancelled(current);
            }
            jdbc.sql("update customer_order set status = 'CANCELLED', cancelled_at = ? where id = ?")
                    .params(Timestamp.from(now), order).update();
            // Any open Payment Attempt is closed as Rejected, so a later outcome for it is rejected (ADR 0005).
            jdbc.sql("update payment_attempt set status = 'REJECTED', settled_at = ? where order_id = ? and status = 'OPEN'")
                    .params(Timestamp.from(now), order).update();
            return new Cancellation.Cancelled(view(customer, order, now).orElseThrow());
        });
    }

    /** The Clock to the microsecond, which is what PostgreSQL stores, so stored and returned times agree. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private Optional<OrderView> view(long customer, long order, Instant now) {
        return jdbc.sql("""
                        select o.id, o.status, o.deadline, o.total, s.id as show_id, e.name as event_name,
                               v.name as venue_name, v.time_zone, s.starts_at, s.ends_at
                        from customer_order o
                        join hold h on h.id = o.hold_id
                        join show s on s.id = h.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where o.id = ? and o.customer_id = ?""")
                .params(order, customer)
                .query((rs, row) -> {
                    Instant deadline = rs.getTimestamp("deadline").toInstant();
                    return new OrderView(rs.getLong("id"), status(rs.getString("status"), deadline, now), deadline, now,
                            new ShowRef(rs.getLong("show_id"), rs.getString("event_name"), rs.getString("venue_name"),
                                    rs.getString("time_zone"), rs.getTimestamp("starts_at").toInstant(),
                                    rs.getTimestamp("ends_at").toInstant()),
                            seats(order), rs.getLong("total"));
                })
                .optional();
    }

    /** The Order's status at {@code now}: a Pending Order is Expired from its deadline on. */
    static OrderStatus status(String stored, Instant deadline, Instant now) {
        OrderStatus status = OrderStatus.valueOf(stored);
        return status == OrderStatus.PENDING && !now.isBefore(deadline) ? OrderStatus.EXPIRED : status;
    }

    private List<OrderedSeat> seats(long order) {
        return jdbc.sql("""
                        select ss.id, st.label, st.category, os.price
                        from order_show_seat os
                        join show_seat ss on ss.id = os.show_seat_id
                        join seat st on st.id = ss.seat_id
                        where os.order_id = ?
                        order by st.row_label, st.seat_number""")
                .param(order)
                .query((rs, row) -> new OrderedSeat(rs.getLong("id"), rs.getString("label"),
                        SeatCategory.valueOf(rs.getString("category")), rs.getLong("price")))
                .list();
    }
}

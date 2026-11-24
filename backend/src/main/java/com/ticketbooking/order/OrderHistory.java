package com.ticketbooking.order;

import com.ticketbooking.order.OrderHistoryPage.OrderSummary;
import com.ticketbooking.order.OrderView.OrderStatus;
import com.ticketbooking.order.OrderView.ShowRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A Customer's Order history: every one of their own Orders, Pending, Paid, Expired or Cancelled,
 * newest first. Read only; it never changes an Order, and an Order past its deadline is listed as
 * Expired by the Clock without anything having touched it (ADR 0004).
 */
@Component
class OrderHistory {

    /** The Customer's Orders, as {@code o}, with their Show, Event and Venue. */
    private static final String FROM_ORDERS = """
            from customer_order o
            join hold h on h.id = o.hold_id
            join show s on s.id = h.show_id
            join event e on e.id = s.event_id
            join venue v on v.id = s.venue_id
            where o.customer_id = :customer
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    OrderHistory(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Page {@code page} (from 0) of the Customer's Orders, at most {@code size} of them, newest
     * first; only those in {@code status} at the Clock's current time, unless it is null.
     */
    OrderHistoryPage of(long customer, OrderStatus status, int page, int size) {
        Instant now = now();
        String where = FROM_ORDERS + "and " + matching(status);
        long total = jdbc.sql("select count(*) " + where)
                .param("customer", customer)
                .param("now", Timestamp.from(now))
                .query(Long.class).single();
        List<OrderSummary> items = jdbc.sql("""
                        select o.id, o.status, o.created_at, o.deadline, o.paid_at, o.cancelled_at, o.total,
                               (select count(*) from order_show_seat os where os.order_id = o.id) as seat_count,
                               s.id as show_id, e.name as event_name, v.name as venue_name, v.time_zone,
                               s.starts_at, s.ends_at
                        """ + where + """

                        order by o.created_at desc, o.id desc
                        limit :limit offset :offset""")
                .param("customer", customer)
                .param("now", Timestamp.from(now))
                .param("limit", size)
                .param("offset", (long) page * size)
                .query((rs, row) -> summary(rs, now))
                .list();
        return new OrderHistoryPage(items, page, size, total, (total + size - 1) / size, now);
    }

    /**
     * The condition for an Order to be in {@code status} at {@code :now}, by the same rule as
     * {@link Orders#status}: a stored Pending Order is Expired from its deadline on.
     */
    private static String matching(OrderStatus status) {
        if (status == null) {
            return "true";
        }
        return switch (status) {
            case PENDING -> "o.status = 'PENDING' and o.deadline > :now";
            case EXPIRED -> "(o.status = 'EXPIRED' or (o.status = 'PENDING' and o.deadline <= :now))";
            case PAID -> "o.status = 'PAID'";
            case CANCELLED -> "o.status = 'CANCELLED'";
        };
    }

    private static OrderSummary summary(ResultSet rs, Instant now) throws SQLException {
        Instant deadline = rs.getTimestamp("deadline").toInstant();
        return new OrderSummary(rs.getLong("id"), Orders.status(rs.getString("status"), deadline, now),
                rs.getTimestamp("created_at").toInstant(), deadline, instant(rs, "paid_at"),
                instant(rs, "cancelled_at"),
                new ShowRef(rs.getLong("show_id"), rs.getString("event_name"), rs.getString("venue_name"),
                        rs.getString("time_zone"), rs.getTimestamp("starts_at").toInstant(),
                        rs.getTimestamp("ends_at").toInstant()),
                rs.getInt("seat_count"), rs.getLong("total"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** The Clock to the microsecond, which is what PostgreSQL stores, so stored and returned times agree. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}

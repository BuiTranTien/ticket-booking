package com.ticketbooking.admin;

import com.ticketbooking.admin.AdminDashboard.ShowSales;
import com.ticketbooking.admin.AdminDashboard.Venue;
import com.ticketbooking.identity.Role;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the Admin dashboard (ADR 0006) straight from the database. Read only. Every figure is read
 * in one repeatable-read transaction, so they all describe the same moment.
 */
@Component
class AdminDashboardQueries {

    /** Every status an Order can be in, in the order the dashboard lists them. */
    private static final List<String> ORDER_STATUSES = List.of("PENDING", "PAID", "EXPIRED", "CANCELLED");

    private final JdbcClient jdbc;
    private final Clock clock;

    AdminDashboardQueries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminDashboard dashboard() {
        Instant now = clock.instant();
        return new AdminDashboard(now, ordersByStatus(now), "VND", revenue(), ticketsSoldPerShow(), accountsByRole(),
                failedOrderConfirmations());
    }

    /** A stored Pending Order is Expired from its deadline on (ADR 0004), so it is counted as such. */
    private Map<String, Long> ordersByStatus(Instant now) {
        Map<String, Long> counts = zeroes(ORDER_STATUSES);
        jdbc.sql("""
                        select case when status = 'PENDING' and deadline <= ? then 'EXPIRED' else status end as status,
                               count(*) as orders
                        from customer_order
                        group by 1""")
                .param(Timestamp.from(now))
                .query((rs, row) -> counts.put(rs.getString("status"), rs.getLong("orders")))
                .list();
        return counts;
    }

    private long revenue() {
        return jdbc.sql("select coalesce(sum(total), 0) from customer_order where status = 'PAID'")
                .query(Long.class).single();
    }

    /** Every Show with its Tickets out of its ShowSeats: one Ticket is issued per Sold ShowSeat. */
    private List<ShowSales> ticketsSoldPerShow() {
        return jdbc.sql("""
                        select s.id, s.starts_at, s.ends_at, e.id as event_id, e.name as event_name,
                               v.id as venue_id, v.name as venue_name, v.city as venue_city,
                               v.time_zone as venue_time_zone,
                               count(ss.id) as capacity, count(t.id) as tickets_sold
                        from show s
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        join show_seat ss on ss.show_id = s.id
                        left join ticket t on t.show_seat_id = ss.id
                        group by s.id, e.id, v.id
                        order by s.starts_at, s.id""")
                .query((rs, row) -> new ShowSales(rs.getLong("id"), rs.getLong("event_id"), rs.getString("event_name"),
                        new Venue(rs.getLong("venue_id"), rs.getString("venue_name"), rs.getString("venue_city"),
                                rs.getString("venue_time_zone")),
                        rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                        rs.getInt("tickets_sold"), rs.getInt("capacity")))
                .list();
    }

    private Map<String, Long> accountsByRole() {
        Map<String, Long> counts = zeroes(Arrays.stream(Role.values()).map(Role::name).toList());
        jdbc.sql("select role, count(*) as accounts from account group by role")
                .query((rs, row) -> counts.put(rs.getString("role"), rs.getLong("accounts")))
                .list();
        return counts;
    }

    private long failedOrderConfirmations() {
        return jdbc.sql("select count(*) from order_confirmation_outbox where status = 'FAILED'")
                .query(Long.class).single();
    }

    private static Map<String, Long> zeroes(List<String> keys) {
        Map<String, Long> counts = new LinkedHashMap<>();
        keys.forEach(key -> counts.put(key, 0L));
        return counts;
    }
}

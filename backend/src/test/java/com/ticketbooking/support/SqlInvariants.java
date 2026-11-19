package com.ticketbooking.support;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The six shared SQL invariants from docs/verification-cases.md, checked directly against
 * PostgreSQL so corruption a response does not show is still caught. Run after every race case
 * ({@link Race} does so automatically). Query Q4 of the browser demo (docs/demo.md) mirrors these
 * checks for a live database; change both together.
 *
 * <p>Expiry happens at the deadline without cleanup, so whether a Hold or Pending Order is still
 * active is judged against the application {@link Clock}, exactly as the application judges it.
 * A Hold that has been checked out is represented by its Order, so the two count once.
 */
public final class SqlInvariants {

    /** Every currently active reservation and the ShowSeats it reserves. Uses {@code :now}. */
    private static final String ACTIVE_RESERVATIONS = """
            with active_reservation (reservation, customer_id, show_seat_id) as (
                select 'hold ' || h.id, h.customer_id, hs.show_seat_id
                from hold h
                join hold_show_seat hs on hs.hold_id = h.id
                where h.status = 'ACTIVE' and h.deadline > :now
                  and not exists (select 1 from customer_order o where o.hold_id = h.id)
                union all
                select 'order ' || o.id, o.customer_id, os.show_seat_id
                from customer_order o
                join order_show_seat os on os.order_id = o.id
                where o.status = 'PENDING' and o.deadline > :now
            )
            """;

    /** Orders that are Expired, including Pending Orders whose deadline has passed, or Cancelled. */
    private static final String ENDED_ORDER = """
            (o.status in ('EXPIRED', 'CANCELLED') or (o.status = 'PENDING' and o.deadline <= :now))
            """;

    private static final List<Invariant> INVARIANTS = List.of(
            // A Sold ShowSeat belongs to its buyer for good, so it counts as an owner here too.
            new Invariant("A ShowSeat has at most one active reservation", ACTIVE_RESERVATIONS + """
                    , owner (show_seat_id) as (
                        select show_seat_id from active_reservation
                        union all
                        select id from show_seat where status = 'SOLD'
                    )
                    select 'show_seat ' || show_seat_id from owner
                    group by show_seat_id having count(*) > 1
                    order by show_seat_id
                    """),
            new Invariant("Every Sold ShowSeat has exactly one Ticket", """
                    select 'show_seat ' || ss.id from show_seat ss
                    where ss.status = 'SOLD'
                      and (select count(*) from ticket t where t.show_seat_id = ss.id) <> 1
                    order by ss.id
                    """),
            new Invariant("Every Ticket belongs to a Paid Order", """
                    select 'ticket ' || t.id from ticket t
                    join customer_order o on o.id = t.order_id
                    where o.status <> 'PAID'
                    order by t.id
                    """),
            new Invariant("No Ticket exists, and no ShowSeat is Sold, for an Expired or Cancelled Order", """
                    select item from (
                        select 'ticket ' || t.id as item, 0 as kind, t.id as id from ticket t
                        join customer_order o on o.id = t.order_id
                        where %1$s
                        union
                        select 'show_seat ' || ss.id, 1, ss.id from show_seat ss
                        join order_show_seat os on os.show_seat_id = ss.id
                        join customer_order o on o.id = os.order_id
                        where ss.status = 'SOLD' and %1$s
                          and not exists (
                              select 1 from order_show_seat paid_os
                              join customer_order paid on paid.id = paid_os.order_id
                              where paid_os.show_seat_id = ss.id and paid.status = 'PAID')
                    ) violation
                    order by kind, id
                    """.formatted(ENDED_ORDER)),
            new Invariant("Ticket codes are unique", """
                    select 'code shared by tickets ' || string_agg(t.id::text, ', ' order by t.id) from ticket t
                    group by t.code having count(*) > 1
                    order by min(t.id)
                    """),
            new Invariant("No Customer has more than one active reservation", ACTIVE_RESERVATIONS + """
                    select 'customer ' || customer_id from active_reservation
                    group by customer_id having count(distinct reservation) > 1
                    order by customer_id
                    """));

    private final JdbcClient jdbc;
    private final Clock clock;

    SqlInvariants(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Each violation as "invariant: offending row", in invariant order; empty when all hold. */
    public List<String> violations() {
        Timestamp now = Timestamp.from(clock.instant());
        List<String> violations = new ArrayList<>();
        for (Invariant invariant : INVARIANTS) {
            jdbc.sql(invariant.sql()).param("now", now).query(String.class).list()
                    .forEach(row -> violations.add(invariant.name() + ": " + row));
        }
        return violations;
    }

    public void assertSatisfied() {
        List<String> violations = violations();
        if (!violations.isEmpty()) {
            throw new AssertionError("SQL invariants violated:\n  " + String.join("\n  ", violations));
        }
    }

    private record Invariant(String name, String sql) {
    }
}

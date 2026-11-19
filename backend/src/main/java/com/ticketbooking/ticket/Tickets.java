package com.ticketbooking.ticket;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import com.ticketbooking.catalogue.SalesCutoff;
import com.ticketbooking.catalogue.SeatCategory;
import com.ticketbooking.order.OrderView.ShowRef;
import com.ticketbooking.ticket.MyTickets.PaidOrderTickets;
import com.ticketbooking.ticket.MyTickets.ShowTickets;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Tickets: proof of purchase for Sold ShowSeats (glossary, ADR 0005). Each ShowSeat of a Paid
 * Order gets exactly one Ticket, which the {@code ticket.show_seat_id} unique constraint
 * guarantees even if issuance were ever attempted twice.
 *
 * <p>A Ticket has a secret Ticket code of 256 random bits, generated once and never changed, and
 * a short Ticket reference of 40 random bits for talking about it. The reference identifies a
 * Ticket in conversation but is not a credential and never stands in for the code.
 */
@Component
public class Tickets {

    /** Crockford's Base32 alphabet: no I, L, O or U, so a reference read aloud is unambiguous. */
    private static final char[] REFERENCE_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();

    private static final Base64.Encoder CODE_ENCODING = Base64.getUrlEncoder().withoutPadding();

    private final JdbcClient jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    Tickets(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Issues one Ticket for each ShowSeat of {@code order}, as part of the caller's transaction,
     * which has made the Order Paid and its ShowSeats Sold.
     */
    public void issue(long order, Instant issuedAt) {
        List<Long> seats = jdbc.sql("""
                        select os.show_seat_id from order_show_seat os
                        join show_seat ss on ss.id = os.show_seat_id join seat st on st.id = ss.seat_id
                        where os.order_id = ? order by st.row_label, st.seat_number""")
                .param(order).query(Long.class).list();
        for (long seat : seats) {
            issue(order, seat, issuedAt);
        }
    }

    /** The Tickets of {@code order} in seat-map order; empty unless it is Paid. */
    public List<TicketView> ofOrder(long order) {
        return jdbc.sql("""
                        select t.id, t.reference, t.show_seat_id, st.label, st.category, t.issued_at
                        from ticket t join show_seat ss on ss.id = t.show_seat_id join seat st on st.id = ss.seat_id
                        where t.order_id = ? order by st.row_label, st.seat_number""")
                .param(order)
                .query((rs, row) -> listed(rs))
                .list();
    }

    /** "My tickets": the Customer's own Tickets, grouped by Show and Order, newest first. */
    public MyTickets ofCustomer(long customer) {
        Instant now = now();
        List<OwnedRow> rows = jdbc.sql("""
                        select t.id, t.reference, t.show_seat_id, st.label, st.category, t.issued_at, t.order_id,
                               s.id as show_id, e.name as event_name, v.name as venue_name, v.time_zone,
                               s.starts_at, s.ends_at
                        from ticket t
                        join customer_order o on o.id = t.order_id
                        join show_seat ss on ss.id = t.show_seat_id
                        join seat st on st.id = ss.seat_id
                        join show s on s.id = ss.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where o.customer_id = ?
                        order by t.issued_at desc, t.order_id desc, st.row_label, st.seat_number""")
                .param(customer)
                .query((rs, row) -> new OwnedRow(showRef(rs), rs.getLong("order_id"), listed(rs)))
                .list();
        // Rows come newest Order first, so grouping in encounter order puts each Show where its
        // newest Order is and keeps its Orders newest first.
        Map<ShowRef, Map<Long, List<TicketView>>> byShowAndOrder = rows.stream().collect(groupingBy(
                OwnedRow::show, LinkedHashMap::new,
                groupingBy(OwnedRow::order, LinkedHashMap::new, mapping(OwnedRow::ticket, toList()))));
        List<ShowTickets> grouped = byShowAndOrder.entrySet().stream()
                .map(show -> new ShowTickets(show.getKey(), hasTakenPlace(show.getKey(), now),
                        show.getValue().entrySet().stream()
                                .map(order -> new PaidOrderTickets(order.getKey(),
                                        order.getValue().getFirst().issuedAt(), order.getValue()))
                                .toList()))
                .toList();
        return new MyTickets(now, grouped);
    }

    /**
     * The Customer's own Ticket with its secret code; empty for another Customer's Ticket or an
     * unknown id, which are never told apart.
     */
    public Optional<OwnedTicket> find(long customer, long ticket) {
        Instant now = now();
        return jdbc.sql("""
                        select t.id, t.reference, t.code, st.label, st.category, t.order_id,
                               s.id as show_id, e.name as event_name, v.name as venue_name, v.time_zone,
                               s.starts_at, s.ends_at
                        from ticket t
                        join customer_order o on o.id = t.order_id
                        join show_seat ss on ss.id = t.show_seat_id
                        join seat st on st.id = ss.seat_id
                        join show s on s.id = ss.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where t.id = ? and o.customer_id = ?""")
                .params(ticket, customer)
                .query((rs, row) -> {
                    ShowRef show = showRef(rs);
                    return new OwnedTicket(rs.getLong("id"), rs.getString("reference"), rs.getString("code"),
                            TicketStatus.VALID, rs.getString("label"), SeatCategory.valueOf(rs.getString("category")),
                            rs.getLong("order_id"), show, hasTakenPlace(show, now), now);
                })
                .optional();
    }

    /**
     * Resolves a Ticket code, compared exactly, to its one Valid Ticket for the purchased Show and
     * seat; an unknown code, or a Ticket reference in its place, resolves to nothing. Internal
     * only, with no HTTP endpoint: this is where a future scanner would plug in.
     */
    public Optional<ResolvedTicket> resolve(String code) {
        return jdbc.sql("""
                        select t.id, ss.show_id, ss.id as show_seat_id, st.label
                        from ticket t join show_seat ss on ss.id = t.show_seat_id join seat st on st.id = ss.seat_id
                        where t.code = ?""")
                .param(code)
                .query((rs, row) -> new ResolvedTicket(rs.getLong("id"), TicketStatus.VALID, rs.getLong("show_id"),
                        rs.getLong("show_seat_id"), rs.getString("label")))
                .optional();
    }

    /** One listed Ticket with the Show and Paid Order it is grouped under. */
    private record OwnedRow(ShowRef show, long order, TicketView ticket) {
    }

    /**
     * A Show has taken place from the moment it starts, by the server Clock: the same moment as its
     * Sales Cutoff.
     */
    private static boolean hasTakenPlace(ShowRef show, Instant now) {
        return !SalesCutoff.salesOpen(show.startsAt(), now);
    }

    private static TicketView listed(ResultSet rs) throws SQLException {
        return new TicketView(rs.getLong("id"), rs.getString("reference"), rs.getLong("show_seat_id"),
                rs.getString("label"), SeatCategory.valueOf(rs.getString("category")), TicketStatus.VALID,
                rs.getTimestamp("issued_at").toInstant());
    }

    private static ShowRef showRef(ResultSet rs) throws SQLException {
        return new ShowRef(rs.getLong("show_id"), rs.getString("event_name"), rs.getString("venue_name"),
                rs.getString("time_zone"), rs.getTimestamp("starts_at").toInstant(),
                rs.getTimestamp("ends_at").toInstant());
    }

    /** The Clock to the microsecond, which is what PostgreSQL stores, so stored and returned times agree. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * Inserts the ShowSeat's Ticket, drawing a fresh reference in the unlikely case one is taken.
     * A second Ticket for the ShowSeat still fails on its unique constraint.
     */
    private void issue(long order, long showSeat, Instant issuedAt) {
        Optional<Long> issued;
        do {
            issued = jdbc.sql("""
                            insert into ticket (order_id, show_seat_id, code, reference, issued_at)
                            values (?, ?, ?, ?, ?)
                            on conflict (reference) do nothing
                            returning id""")
                    .params(order, showSeat, code(), reference(), Timestamp.from(issuedAt))
                    .query(Long.class).optional();
        } while (issued.isEmpty());
    }

    private String code() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return CODE_ENCODING.encodeToString(bytes);
    }

    /** Eight Base32 characters, shown as two groups of four, e.g. {@code 7K3M-Q9XD}. */
    private String reference() {
        StringBuilder reference = new StringBuilder(9);
        for (int i = 0; i < 8; i++) {
            if (i == 4) {
                reference.append('-');
            }
            reference.append(REFERENCE_ALPHABET[random.nextInt(REFERENCE_ALPHABET.length)]);
        }
        return reference.toString();
    }
}

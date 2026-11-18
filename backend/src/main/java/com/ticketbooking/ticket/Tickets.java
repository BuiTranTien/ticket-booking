package com.ticketbooking.ticket;

import com.ticketbooking.catalogue.SeatCategory;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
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
    private final SecureRandom random = new SecureRandom();

    Tickets(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
                .query((rs, row) -> new TicketView(rs.getLong("id"), rs.getString("reference"),
                        rs.getLong("show_seat_id"), rs.getString("label"), SeatCategory.valueOf(rs.getString("category")),
                        rs.getTimestamp("issued_at").toInstant()))
                .list();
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

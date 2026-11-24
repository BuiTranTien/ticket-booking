package com.ticketbooking.ticket;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_2;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.SqlInvariants;
import com.ticketbooking.support.TestCustomers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Cases T-01 and T-02: the internal operation that resolves a Ticket code to its Ticket. It has no
 * HTTP endpoint (a future scanner plugs in here), so it is exercised at the application level;
 * the Tickets are bought over HTTP as the browser app does.
 */
@IntegrationTest
class TicketLookupTest {

    @Autowired
    Tickets tickets;

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    SqlInvariants invariants;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
    }

    @Test
    void t01_every_sold_show_seat_has_exactly_one_ticket_whose_unique_code_resolves_to_it() {
        long eventOneAtA = showId(EVENT_1, VENUE_A);
        long eventTwoAtB = showId(EVENT_2, VENUE_B);
        pay(customers.signIn(CUSTOMER_1), eventOneAtA, "A1", "A2", "C3");
        pay(customers.signIn(CUSTOMER_2), eventOneAtA, "E8");
        pay(customers.signIn(CUSTOMER_1), eventTwoAtB, "A1");

        List<String> codes = jdbc.sql("select code from ticket").query(String.class).list();

        assertThat(codes).hasSize(5).doesNotHaveDuplicates();
        assertThat(codes.stream().map(code -> tickets.resolve(code).orElseThrow().showSeatId()))
                .as("one Ticket for each Sold ShowSeat")
                .containsExactlyInAnyOrderElementsOf(jdbc.sql("select id from show_seat where status = 'SOLD'")
                        .query(Long.class).list());
        invariants.assertSatisfied();
    }

    @Test
    void t02_a_ticket_code_resolves_to_exactly_one_valid_ticket_for_the_purchased_show_and_seat() {
        long eventOneAtA = showId(EVENT_1, VENUE_A);
        long eventTwoAtB = showId(EVENT_2, VENUE_B);
        long first = pay(customers.signIn(CUSTOMER_1), eventOneAtA, "B4");
        long second = pay(customers.signIn(CUSTOMER_2), eventTwoAtB, "B4");

        ResolvedTicket resolved = tickets.resolve(code(first)).orElseThrow();

        assertThat(resolved.ticketId()).isEqualTo(ticketId(first));
        assertThat(resolved.status()).isEqualTo(TicketStatus.VALID);
        assertThat(resolved.showId()).isEqualTo(eventOneAtA);
        assertThat(resolved.showSeatId()).isEqualTo(showSeatId(eventOneAtA, "B4"));
        assertThat(resolved.seatLabel()).isEqualTo("B4");

        ResolvedTicket other = tickets.resolve(code(second)).orElseThrow();
        assertThat(other.showId()).as("the same seat label at another Show is another Ticket").isEqualTo(eventTwoAtB);
        assertThat(other.showSeatId()).isEqualTo(showSeatId(eventTwoAtB, "B4"));
    }

    @Test
    void t02_an_unknown_code_or_a_ticket_reference_resolves_to_nothing() {
        long order = pay(customers.signIn(CUSTOMER_1), showId(EVENT_1, VENUE_A), "A1");
        String code = code(order);

        assertThat(tickets.resolve("not-a-ticket-code")).isEmpty();
        assertThat(tickets.resolve(code.toUpperCase().equals(code) ? code.toLowerCase() : code.toUpperCase()))
                .as("codes are compared exactly").isEmpty();
        assertThat(tickets.resolve(code + "x")).isEmpty();
        assertThat(tickets.resolve(reference(order))).as("a reference is not a credential").isEmpty();
        assertThat(tickets.resolve("")).isEmpty();
        assertThat(tickets.resolve(code)).isPresent();
    }

    // --- helpers -------------------------------------------------------------------------------

    /** Holds these seats of {@code show}, checks them out, pays successfully and returns the Paid Order's id. */
    private long pay(BrowserSession customer, long show, String... labels) {
        ApiResponse hold = customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(),
                "showSeatIds", List.of(labels).stream().map(label -> showSeatId(show, label)).toList()));
        assertThat(hold.status()).as("holding %s", List.of(labels)).isEqualTo(201);
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.body().get("id").asLong(), "revision", hold.body().get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        long orderId = order.body().get("id").asLong();
        ApiResponse attempt = customer.post("/api/orders/" + orderId + "/payment-attempts", null);
        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt.body().get("id").asLong() + "/confirm",
                Map.of("outcome", "SUCCESS"));
        assertThat(paid.status()).as("paying").isEqualTo(200);
        return orderId;
    }

    /** The code of a single-seat Order's one Ticket. */
    private String code(long order) {
        return jdbc.sql("select code from ticket where order_id = ?").param(order).query(String.class).single();
    }

    private String reference(long order) {
        return jdbc.sql("select reference from ticket where order_id = ?").param(order).query(String.class).single();
    }

    private long ticketId(long order) {
        return jdbc.sql("select id from ticket where order_id = ?").param(order).query(Long.class).single();
    }

    private long showSeatId(long show, String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.label = ?""")
                .params(show, label).query(Long.class).single();
    }

    private long showId(String event, String venue) {
        return jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(event, venue).query(Long.class).single();
    }
}

package com.ticketbooking.ticket;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_2;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.OwnershipIsolation;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * "My tickets" over HTTP (glossary: Ticket): the signed-in Customer's own Tickets grouped by Show
 * and Order, newest first, and the owner-only Ticket API, the one place the secret Ticket code is
 * returned so the browser can draw its QR.
 */
@IntegrationTest
class MyTicketsTest {

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
    }

    @Test
    void t04_my_tickets_lists_only_the_owners_tickets_grouped_by_show_and_order_newest_first() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long firstShow = showId(EVENT_1, VENUE_A);
        long secondShow = showId(EVENT_2, VENUE_B);
        long first = pay(owner, firstShow, "A1", "C3");
        clock.advance(Duration.ofMinutes(1));
        long second = pay(owner, secondShow, "B4");
        clock.advance(Duration.ofMinutes(1));
        long third = pay(owner, firstShow, "A5");
        pay(other, firstShow, "A2");

        ApiResponse response = owner.get("/api/tickets");

        assertThat(response.status()).isEqualTo(200);
        JsonNode shows = response.body().get("shows");
        assertThat(shows.valueStream().map(show -> show.get("show").get("id").asLong()))
                .as("Shows by their newest Order").containsExactly(firstShow, secondShow);
        JsonNode group = shows.get(0);
        assertThat(group.get("show").get("eventName").asString()).isEqualTo(EVENT_1);
        assertThat(group.get("show").get("venueName").asString()).isEqualTo(VENUE_A);
        assertThat(group.get("show").get("venueTimeZone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(group.get("show").get("startsAt").asString()).isEqualTo(startsAt(firstShow));
        assertThat(group.get("hasTakenPlace").asBoolean()).isFalse();
        assertThat(group.get("orders").valueStream().map(order -> order.get("id").asLong()))
                .as("Orders newest first").containsExactly(third, first);
        assertThat(shows.get(1).get("orders").valueStream().map(order -> order.get("id").asLong()))
                .containsExactly(second);

        JsonNode tickets = group.get("orders").get(1).get("tickets");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("seatLabel").asString())).containsExactly("A1", "C3");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("category").asString()))
                .containsExactly("PREMIUM", "STANDARD");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("status").asString())).containsOnly("VALID");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("reference").asString()))
                .containsExactlyElementsOf(storedReferences(first));
        assertThat(allTickets(response.body()))
                .as("only the owner's Tickets").hasSize(4)
                .as("a list never carries the secret Ticket code, a price or personal details")
                .allMatch(ticket -> !ticket.has("code") && !ticket.has("price") && !ticket.has("email"));
        assertThat(response.body().toString()).doesNotContain(storedCodes().toArray(String[]::new));
    }

    @Test
    void t04_the_owner_only_ticket_api_returns_the_ticket_code_and_another_customers_ticket_is_the_same_not_found_as_an_unknown_one() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long show = showId(EVENT_1, VENUE_A);
        long order = pay(owner, show, "C3");
        long ticket = jdbc.sql("select id from ticket where order_id = ?").param(order).query(Long.class).single();

        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/tickets/" + id), owner, other, ticket, ticket + 1000);

        assertThat(own.status()).isEqualTo(200);
        JsonNode body = own.body();
        assertThat(body.get("id").asLong()).isEqualTo(ticket);
        assertThat(body.get("code").asString()).isEqualTo(storedCode(ticket));
        assertThat(own.headers().firstValue("Cache-Control")).as("the code is never cached")
                .hasValueSatisfying(value -> assertThat(value).contains("no-store"));
        assertThat(body.get("reference").asString()).isEqualTo(storedReferences(order).getFirst());
        assertThat(body.get("status").asString()).isEqualTo("VALID");
        assertThat(body.get("seatLabel").asString()).isEqualTo("C3");
        assertThat(body.get("category").asString()).isEqualTo("STANDARD");
        assertThat(body.get("orderId").asLong()).isEqualTo(order);
        assertThat(body.get("show").get("id").asLong()).isEqualTo(show);
        assertThat(body.get("show").get("eventName").asString()).isEqualTo(EVENT_1);
        assertThat(body.get("show").get("venueName").asString()).isEqualTo(VENUE_A);
        assertThat(body.get("hasTakenPlace").asBoolean()).isFalse();
        assertThat(body.get("serverTime").asString()).isEqualTo(clock.instant().toString());
        assertThat(body.has("price")).as("no price on a Ticket").isFalse();
        assertThat(body.toString()).as("nothing personal on a Ticket").doesNotContain(CUSTOMER_1.email());
        assertThat(anonymousGet("/api/tickets/" + ticket)).isEqualTo(401);
    }

    @Test
    void t03_from_the_shows_start_its_tickets_are_labelled_as_taken_place_and_stay_valid_and_openable() {
        long show = showId(EVENT_1, VENUE_A);
        long order = pay(customers.signIn(CUSTOMER_1), show, "A1");
        long ticket = jdbc.sql("select id from ticket where order_id = ?").param(order).query(Long.class).single();
        String code = storedCode(ticket);
        Instant startsAt = Instant.parse(startsAt(show));

        // The Show starts more than seven days on, past the first Session's lifetime; Tickets belong
        // to the Customer, so a new Session sees them.
        clock.set(startsAt.minusMillis(1));
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        assertThat(owner.get("/api/tickets").body().get("shows").get(0).get("hasTakenPlace").asBoolean())
                .as("1 ms before the Show's start").isFalse();
        assertThat(owner.get("/api/tickets/" + ticket).body().get("hasTakenPlace").asBoolean()).isFalse();

        clock.set(startsAt);
        JsonNode atTheStart = owner.get("/api/tickets").body().get("shows").get(0);
        assertThat(atTheStart.get("hasTakenPlace").asBoolean()).as("exactly at the Show's start").isTrue();

        clock.set(startsAt.plus(Duration.ofDays(30)));
        owner = customers.signIn(CUSTOMER_1);
        JsonNode later = owner.get("/api/tickets").body().get("shows").get(0);
        assertThat(later.get("hasTakenPlace").asBoolean()).isTrue();
        assertThat(later.get("orders").get(0).get("tickets").get(0).get("status").asString())
                .as("a Ticket is always Valid").isEqualTo("VALID");
        ApiResponse opened = owner.get("/api/tickets/" + ticket);
        assertThat(opened.status()).as("still openable").isEqualTo(200);
        assertThat(opened.body().get("hasTakenPlace").asBoolean()).isTrue();
        assertThat(opened.body().get("status").asString()).isEqualTo("VALID");
        assertThat(opened.body().get("code").asString()).as("the code never changes").isEqualTo(code);
        assertThat(storedCode(ticket)).isEqualTo(code);
    }

    @Test
    void a_customer_without_tickets_has_an_empty_list() {
        ApiResponse response = customers.signIn(CUSTOMER_1).get("/api/tickets");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("shows").isEmpty()).isTrue();
    }

    @Test
    void my_tickets_requires_signing_in() {
        assertThat(customers.signIn(CUSTOMER_1).get("/api/tickets").status()).isEqualTo(200);
        assertThat(anonymousGet("/api/tickets")).isEqualTo(401);
    }

    // --- helpers -------------------------------------------------------------------------------

    @Autowired
    ApiClient api;

    private int anonymousGet(String path) {
        return api.get(path).status();
    }

    /** Holds these seats of {@code show}, checks them out, pays successfully and returns the Paid Order's id. */
    private long pay(BrowserSession customer, long show, String... labels) {
        ApiResponse hold = customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds(show, labels)));
        assertThat(hold.status()).as("holding %s", List.of(labels)).isEqualTo(201);
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.body().get("id").asLong(), "revision", hold.body().get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        long orderId = order.body().get("id").asLong();
        ApiResponse attempt = customer.post("/api/orders/" + orderId + "/payment-attempts", null);
        assertThat(attempt.status()).as("starting to pay").isEqualTo(201);
        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt.body().get("id").asLong() + "/confirm",
                Map.of("outcome", "SUCCESS"));
        assertThat(paid.status()).as("paying").isEqualTo(200);
        return orderId;
    }

    private static List<JsonNode> allTickets(JsonNode myTickets) {
        return myTickets.get("shows").valueStream()
                .flatMap(show -> show.get("orders").valueStream())
                .flatMap(order -> order.get("tickets").valueStream())
                .toList();
    }

    /** The Order's Ticket references in seat-map order. */
    private List<String> storedReferences(long order) {
        return jdbc.sql("""
                        select t.reference from ticket t join show_seat ss on ss.id = t.show_seat_id
                        join seat st on st.id = ss.seat_id where t.order_id = ? order by st.row_label, st.seat_number""")
                .param(order).query(String.class).list();
    }

    private String storedCode(long ticket) {
        return jdbc.sql("select code from ticket where id = ?").param(ticket).query(String.class).single();
    }

    private List<String> storedCodes() {
        return jdbc.sql("select code from ticket").query(String.class).list();
    }

    private String startsAt(long show) {
        return jdbc.sql("select starts_at from show where id = ?").param(show)
                .query((rs, row) -> rs.getTimestamp("starts_at").toInstant().toString()).single();
    }

    private List<Long> showSeatIds(long show, String... labels) {
        return List.of(labels).stream()
                .map(label -> jdbc.sql("""
                                select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                                where ss.show_id = ? and st.label = ?""")
                        .params(show, label).query(Long.class).single())
                .toList();
    }

    private long showId(String event, String venue) {
        return jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(event, venue).query(Long.class).single();
    }
}

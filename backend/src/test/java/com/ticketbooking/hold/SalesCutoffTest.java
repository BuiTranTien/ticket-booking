package com.ticketbooking.hold;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_2;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.SqlInvariants;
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
 * The Sales Cutoff (glossary): from the moment a Show starts, by the application Clock, no new
 * Hold can be acquired for it and no Hold can be replaced with a selection in it (cases S-01, S-02),
 * while a Pending Order that exists still pays until its own deadline (case S-03).
 */
@IntegrationTest
class SalesCutoffTest {

    /** The seeded start of Event 1 at Venue A: 19:30 in Ho Chi Minh City, a week after the first startup. */
    private static final Instant STARTS_AT = Instant.parse("2030-01-08T12:30:00Z");

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    SqlInvariants invariants;

    @Autowired
    JdbcClient jdbc;

    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        show = showId(EVENT_1, VENUE_A);
        assertThat(api.get("/api/shows/" + show).body().get("startsAt").asString()).isEqualTo(STARTS_AT.toString());
    }

    @Test
    void s01_a_hold_requested_at_or_after_the_shows_start_is_rejected_and_reserves_nothing() {
        BrowserSession justBeforeStart = signInAt(STARTS_AT.minusMillis(1));
        ApiResponse justBefore = acquire(justBeforeStart, show, "A1");
        assertThat(justBefore.status()).as("1 ms before the start").isEqualTo(201);
        cancel(justBeforeStart, justBefore.body());

        for (Instant at : List.of(STARTS_AT, STARTS_AT.plus(Duration.ofHours(1)))) {
            BrowserSession customer = signInAt(at);
            ApiResponse rejected = acquire(customer, show, "A2");

            assertThat(rejected.status()).as("at %s", at).isEqualTo(409);
            assertThat(rejected.body().get("reason").asString()).isEqualTo("SALES_CLOSED");
            assertThat(rejected.body().get("message").asString())
                    .isEqualTo("Sales for this Show have closed because it has started.");
            assertThat(customer.get("/api/holds/current").status()).isEqualTo(204);
            assertThat(available(show, "A2")).containsExactly(true);
        }
    }

    @Test
    void retrying_an_acquisition_made_before_the_start_returns_that_hold_rather_than_a_rejection() {
        BrowserSession customer = signInAt(STARTS_AT.minus(Duration.ofMinutes(1)));
        UUID request = UUID.randomUUID();
        List<Long> seats = showSeatIds(show, "A1");
        JsonNode hold = customer.post("/api/holds", Map.of("requestId", request.toString(), "showSeatIds", seats)).body();

        clock.set(STARTS_AT);
        ApiResponse retry = customer.post("/api/holds", Map.of("requestId", request.toString(), "showSeatIds", seats));

        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body().get("id").asLong()).isEqualTo(hold.get("id").asLong());
        assertThat(retry.body().get("status").asString()).isEqualTo("ACTIVE");
        assertThat(retry.body().get("deadline").asString()).isEqualTo(hold.get("deadline").asString());
    }

    @Test
    void s02_a_hold_cannot_be_moved_into_a_show_that_has_started_and_keeps_its_seats_and_deadline() {
        long laterShow = showId(EVENT_2, VENUE_A);
        BrowserSession customer = signInAt(STARTS_AT.minus(Duration.ofMinutes(2)));
        JsonNode hold = acquire(customer, laterShow, "C1").body();

        clock.set(STARTS_AT);
        ApiResponse rejected = replace(customer, hold, showSeatIds(show, "A1", "A2"));

        assertSalesClosed(rejected);
        assertUntouched(customer, hold, laterShow, "C1");
        assertThat(available(show, "A1", "A2")).containsExactly(true, true);
    }

    @Test
    void s02_a_hold_on_a_show_that_has_started_cannot_change_its_seats_there() {
        BrowserSession customer = signInAt(STARTS_AT.minus(Duration.ofMinutes(2)));
        JsonNode hold = acquire(customer, show, "A1", "A2").body();

        clock.set(STARTS_AT.minusMillis(1));
        JsonNode changed = replace(customer, hold, showSeatIds(show, "A1")).body();
        assertThat(changed.get("status").asString()).as("1 ms before the start").isEqualTo("ACTIVE");
        assertThat(labels(changed)).containsExactly("A1");

        clock.set(STARTS_AT);
        ApiResponse rejected = replace(customer, changed, showSeatIds(show, "A1", "A3"));

        assertSalesClosed(rejected);
        assertUntouched(customer, changed, show, "A1");
        assertThat(available(show, "A1", "A2", "A3")).containsExactly(false, true, true);
    }

    @Test
    void s03_a_pending_order_still_pays_after_its_show_has_started_until_its_own_deadline() {
        BrowserSession customer = signInAt(STARTS_AT.minus(Duration.ofMinutes(2)));
        JsonNode hold = acquire(customer, show, "A1", "A2").body();
        Instant deadline = Instant.parse(hold.get("deadline").asString());
        clock.set(STARTS_AT.minus(Duration.ofMinutes(1)));
        long order = customer.post("/api/orders",
                Map.of("holdId", hold.get("id").asLong(), "revision", hold.get("revision").asInt()))
                .body().get("id").asLong();

        clock.set(STARTS_AT);
        ApiResponse started = customer.post("/api/orders/" + order + "/payment-attempts", null);
        assertThat(started.status()).as("paying can start after the Show has started").isEqualTo(201);
        long attempt = started.body().get("id").asLong();

        clock.set(deadline.minusMillis(1));
        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", "SUCCESS"));

        assertThat(paid.status()).as("the Sales Cutoff stops new Holds, not payment").isEqualTo(200);
        assertThat(paid.body().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(paid.body().get("order").get("status").asString()).isEqualTo("PAID");
        assertThat(paid.body().get("tickets").valueStream().map(ticket -> ticket.get("seatLabel").asString()))
                .containsExactly("A1", "A2");
        assertThat(jdbc.sql("select status from customer_order where id = ?").param(order).query(String.class).single())
                .isEqualTo("PAID");
        assertThat(jdbc.sql("""
                        select st.label from ticket t join show_seat ss on ss.id = t.show_seat_id
                        join seat st on st.id = ss.seat_id
                        where t.order_id = ? and ss.status = 'SOLD' order by st.label""")
                .param(order).query(String.class).list()).containsExactly("A1", "A2");
        invariants.assertSatisfied();
    }

    @Test
    void the_catalogue_and_seat_map_show_a_started_show_as_closed_for_booking() {
        long laterShow = showId(EVENT_2, VENUE_A);

        clock.set(STARTS_AT.minusMillis(1));
        assertThat(salesOpen(show)).as("1 ms before the start").containsExactly(true, true);

        clock.set(STARTS_AT);
        assertThat(salesOpen(show)).as("at the start").containsExactly(false, false);
        assertThat(salesOpen(laterShow)).as("a Show that has not started").containsExactly(true, true);
    }

    // --- helpers -------------------------------------------------------------------------------

    /** Whether sales are open for {@code show} on its seat map and in the list of Events. */
    private List<Boolean> salesOpen(long show) {
        boolean onSeatMap = api.get("/api/shows/" + show).body().get("salesOpen").asBoolean();
        boolean inCatalogue = api.get("/api/events").body().get("items").valueStream()
                .flatMap(event -> event.get("shows").valueStream())
                .filter(summary -> summary.get("id").asLong() == show)
                .findFirst().orElseThrow().get("salesOpen").asBoolean();
        return List.of(onSeatMap, inCatalogue);
    }

    private static void assertSalesClosed(ApiResponse response) {
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.body().get("reason").asString()).isEqualTo("SALES_CLOSED");
        assertThat(response.body().get("message").asString())
                .isEqualTo("Sales for this Show have closed because it has started.");
    }

    /** The Hold is still active on {@code show} with exactly {@code labels}, its revision and its deadline. */
    private static void assertUntouched(BrowserSession customer, JsonNode hold, long show, String... labels) {
        JsonNode current = customer.get("/api/holds/" + hold.get("id").asLong()).body();
        assertThat(current.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(current.get("revision").asInt()).isEqualTo(hold.get("revision").asInt());
        assertThat(current.get("deadline").asString()).isEqualTo(hold.get("deadline").asString());
        assertThat(current.get("show").get("id").asLong()).isEqualTo(show);
        assertThat(labels(current)).containsExactly(labels);
    }

    private static ApiResponse replace(BrowserSession customer, JsonNode hold, List<Long> showSeatIds) {
        return customer.post("/api/holds/" + hold.get("id").asLong() + "/replace",
                Map.of("revision", hold.get("revision").asInt(), "showSeatIds", showSeatIds));
    }

    private static List<String> labels(JsonNode hold) {
        return hold.get("seats").valueStream().map(seat -> seat.get("label").asString()).toList();
    }

    /** Moves the Clock to {@code at} and signs in then, since a Session from a week earlier has ended. */
    private BrowserSession signInAt(Instant at) {
        clock.set(at);
        return customers.signIn(CUSTOMER_1);
    }

    private ApiResponse acquire(BrowserSession customer, long show, String... labels) {
        return customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds(show, labels)));
    }

    private static ApiResponse cancel(BrowserSession customer, JsonNode hold) {
        return customer.post("/api/holds/" + hold.get("id").asLong() + "/cancel",
                Map.of("revision", hold.get("revision").asInt()));
    }

    private List<Boolean> available(long show, String... labels) {
        JsonNode seats = api.get("/api/shows/" + show).body().get("seats");
        return List.of(labels).stream()
                .map(label -> seats.valueStream().filter(seat -> seat.get("label").asString().equals(label))
                        .findFirst().orElseThrow().get("available").asBoolean())
                .toList();
    }

    private List<Long> showSeatIds(long show, String... labels) {
        return List.of(labels).stream().map(label -> jdbc.sql("""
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

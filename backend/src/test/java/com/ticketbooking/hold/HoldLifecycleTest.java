package com.ticketbooking.hold;

import static com.ticketbooking.support.SeedCatalogue.DRAFT;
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
import com.ticketbooking.support.Responses;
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

/** The Hold lifecycle over HTTP (ADR 0003): acquiring, viewing, cancelling and expiring a Hold. */
@IntegrationTest
class HoldLifecycleTest {

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    Instant now;
    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        now = clock.instant();
        show = showId(EVENT_1, VENUE_A);
    }

    @Test
    void a_customer_acquires_a_hold_on_show_seats_for_fifteen_minutes() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);

        ApiResponse response = acquire(customer, UUID.randomUUID(), "A1", "A2", "C3");

        assertThat(response.status()).isEqualTo(201);
        JsonNode hold = response.body();
        assertThat(hold.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(Instant.parse(hold.get("deadline").asString())).isEqualTo(Instant.parse("2030-01-01T09:15:00Z"));
        assertThat(hold.get("show").get("id").asLong()).isEqualTo(show);
        assertThat(labels(hold)).containsExactly("A1", "A2", "C3");
        assertThat(hold.get("seats").get(0).get("category").asString()).isEqualTo("PREMIUM");
        assertThat(hold.get("seats").get(0).get("price").asLong()).isEqualTo(250_000);
        assertThat(hold.get("seats").get(2).get("price").asLong()).isEqualTo(150_000);

        long id = hold.get("id").asLong();
        assertThat(response.headers().firstValue("Location")).hasValue("/api/holds/" + id);
        assertThat(storedHold(id)).isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
        assertThat(heldLabels(id)).containsExactly("A1", "A2", "C3");
    }

    @Test
    void acquisition_is_all_or_nothing_and_names_the_unavailable_show_seats() {
        BrowserSession first = customers.signIn(CUSTOMER_1);
        BrowserSession second = customers.signIn(CUSTOMER_2);
        assertThat(acquire(first, UUID.randomUUID(), "A1", "A2", "A3").status()).isEqualTo(201);

        ApiResponse rejected = acquire(second, UUID.randomUUID(), "A3", "A4", "A5");

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");
        assertThat(rejected.body().get("message").asString()).isEqualTo("Some of these seats are no longer available: A3.");
        JsonNode unavailable = rejected.body().get("unavailableShowSeats");
        assertThat(unavailable.size()).isEqualTo(1);
        assertThat(unavailable.get(0).get("id").asLong()).isEqualTo(showSeatId(show, "A3"));
        assertThat(unavailable.get(0).get("label").asString()).isEqualTo("A3");
        assertThat(rejected.body().toString()).as("nothing about who holds A3").doesNotContain("deadline", "customer");

        assertThat(holdCount(customerId(CUSTOMER_2))).as("the losing request reserved nothing").isZero();
        assertThat(available("A1", "A2", "A3", "A4", "A5")).containsExactly(false, false, false, true, true);
        assertThat(acquire(second, UUID.randomUUID(), "A4", "A5").status()).as("A4 and A5 stayed free").isEqualTo(201);
    }

    @Test
    void a_draft_events_show_seats_cannot_be_held_exactly_as_if_they_did_not_exist() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long draftSeat = showSeatId(showId(DRAFT, VENUE_B), "A1");
        long nonexistent = jdbc.sql("select max(id) + 1 from show_seat").query(Long.class).single();

        ApiResponse draft = acquireIds(customer, UUID.randomUUID(), List.of(draftSeat));
        ApiResponse missing = acquireIds(customer, UUID.randomUUID(), List.of(nonexistent));

        assertInvalid(draft, "Some of these seats do not exist.");
        Responses.assertIndistinguishable(draft, missing, "a Draft Event's ShowSeat");
        assertThat(holdCount(customerId(CUSTOMER_1))).isZero();
    }

    @Test
    void an_invalid_selection_is_rejected_with_an_explanation_and_the_existing_hold_is_preserved() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long existing = acquire(customer, UUID.randomUUID(), "E1").body().get("id").asLong();
        long otherShow = showId(EVENT_2, VENUE_A);
        long nonexistent = jdbc.sql("select max(id) + 1 from show_seat").query(Long.class).single();

        assertInvalid(acquireIds(customer, UUID.randomUUID(), List.of()), "Choose at least one seat.");
        assertInvalid(acquire(customer, UUID.randomUUID(), "B1", "B2", "B3", "B4", "B5", "B6", "B7"),
                "A Hold can have at most 6 seats.");
        assertInvalid(acquireIds(customer, UUID.randomUUID(), List.of(showSeatId(show, "B1"), showSeatId(show, "B1"))),
                "Each seat can be chosen only once.");
        assertInvalid(acquireIds(customer, UUID.randomUUID(), List.of(showSeatId(show, "B1"), nonexistent)),
                "Some of these seats do not exist.");
        assertInvalid(acquireIds(customer, UUID.randomUUID(), List.of(showSeatId(show, "B1"), showSeatId(otherShow, "B2"))),
                "All seats of a Hold must be for the same Show.");

        assertThat(holdCount(customerId(CUSTOMER_1))).isEqualTo(1);
        assertThat(storedHold(existing)).isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
        assertThat(heldLabels(existing)).containsExactly("E1");
    }

    @Test
    void a_new_acquisition_while_a_hold_is_active_returns_the_existing_hold_and_never_replaces_it() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode existing = acquire(customer, UUID.randomUUID(), "A1", "A2").body();
        clock.advance(Duration.ofMinutes(1));
        long otherShow = showId(EVENT_2, VENUE_B);

        ApiResponse sameShow = acquire(customer, UUID.randomUUID(), "A5");
        ApiResponse acrossShows = acquireIds(customer, UUID.randomUUID(), showSeatIds(otherShow, "A1"));

        for (ApiResponse conflict : List.of(sameShow, acrossShows)) {
            assertThat(conflict.status()).isEqualTo(409);
            assertThat(conflict.body().get("reason").asString()).isEqualTo("HOLD_EXISTS");
            assertThat(conflict.body().get("message").asString())
                    .isEqualTo("You already have a Hold. Cancel it before holding other seats.");
            JsonNode hold = conflict.body().get("hold");
            assertThat(hold.get("id").asLong()).isEqualTo(existing.get("id").asLong());
            assertThat(hold.get("deadline").asString()).isEqualTo("2030-01-01T09:15:00Z");
            assertThat(labels(hold)).containsExactly("A1", "A2");
        }
        assertThat(holdCount(customerId(CUSTOMER_1))).isEqualTo(1);
        assertThat(available("A1", "A5")).containsExactly(false, true);
    }

    @Test
    void retrying_an_acquisition_returns_the_original_hold_and_deadline_and_creates_nothing() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        UUID request = UUID.randomUUID();
        long id = acquire(customer, request, "A1", "A2").body().get("id").asLong();

        clock.advance(Duration.ofMinutes(2));
        ApiResponse retry = acquire(customer, request, "A1", "A2");

        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body().get("id").asLong()).isEqualTo(id);
        assertThat(retry.body().get("status").asString()).isEqualTo("ACTIVE");
        assertThat(retry.body().get("deadline").asString()).isEqualTo("2030-01-01T09:15:00Z");

        clock.set(Instant.parse("2030-01-01T09:15:00Z"));
        ApiResponse afterExpiry = acquire(customer, request, "A2", "A1");

        assertThat(afterExpiry.status()).isEqualTo(200);
        assertThat(afterExpiry.body().get("id").asLong()).isEqualTo(id);
        assertThat(afterExpiry.body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(afterExpiry.body().get("deadline").asString()).isEqualTo("2030-01-01T09:15:00Z");
        assertThat(holdCount(customerId(CUSTOMER_1))).isEqualTo(1);
        assertThat(storedHold(id)).isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
        assertThat(available("A1", "A2")).as("an expired Hold is never re-acquired implicitly").containsExactly(true, true);

        ApiResponse reused = acquire(customer, request, "A3");
        assertThat(reused.status()).isEqualTo(422);
        assertThat(reused.body().get("message").asString())
                .isEqualTo("This request was already used to hold other seats. Start a new acquisition.");
        assertThat(holdCount(customerId(CUSTOMER_1))).isEqualTo(1);
    }

    @Test
    void reloading_refreshing_or_signing_in_again_resumes_the_same_hold_without_extending_it() {
        BrowserSession tab = customers.signIn(CUSTOMER_1);
        long id = acquire(tab, UUID.randomUUID(), "A1").body().get("id").asLong();

        clock.advance(Duration.ofMinutes(3));
        assertThat(tab.refresh().status()).isEqualTo(200);
        BrowserSession otherDevice = customers.signIn(CUSTOMER_1);

        for (ApiResponse resumed : List.of(tab.get("/api/holds/current"), otherDevice.get("/api/holds/current"),
                otherDevice.get("/api/holds/" + id))) {
            assertThat(resumed.status()).isEqualTo(200);
            assertThat(resumed.body().get("id").asLong()).isEqualTo(id);
            assertThat(resumed.body().get("status").asString()).isEqualTo("ACTIVE");
            assertThat(resumed.body().get("deadline").asString()).isEqualTo("2030-01-01T09:15:00Z");
            assertThat(resumed.body().get("serverTime").asString()).isEqualTo("2030-01-01T09:03:00Z");
            assertThat(labels(resumed.body())).containsExactly("A1");
        }
        assertThat(storedHold(id)).isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
    }

    @Test
    void a_customer_without_an_active_hold_has_no_current_hold() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        acquire(other, UUID.randomUUID(), "A1");

        ApiResponse none = customer.get("/api/holds/current");

        assertThat(none.status()).isEqualTo(204);
        assertThat(none.body()).isNull();
        assertThat(holdCount(customerId(CUSTOMER_1))).isZero();
        assertThat(holdCount(customerId(CUSTOMER_2))).isEqualTo(1);
    }

    @Test
    void another_customers_hold_and_a_nonexistent_hold_are_the_same_not_found() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long hold = acquire(owner, UUID.randomUUID(), "A1").body().get("id").asLong();

        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/holds/" + id), owner, other, hold, hold + 1000);

        assertThat(own.body().get("id").asLong()).isEqualTo(hold);
        assertThat(jdbc.sql("select customer_id from hold where id = ?").param(hold).query(Long.class).single())
                .as("the Hold the other Customer could not see is the owner's").isEqualTo(customerId(CUSTOMER_1));
        assertThat(storedHold(hold)).isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
    }

    @Test
    void cancelling_releases_the_seats_at_once_and_repeating_it_is_harmless() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        UUID request = UUID.randomUUID();
        JsonNode acquired = acquire(owner, request, "A1", "A2").body();
        long hold = acquired.get("id").asLong();
        int revision = acquired.get("revision").asInt();
        clock.advance(Duration.ofMinutes(1));

        ApiResponse cancelled = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> cancel(as, id, revision), owner, other, hold, hold + 1000);

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.body().get("deadline").asString()).isEqualTo("2030-01-01T09:15:00Z");
        assertThat(storedHold(hold)).isEqualTo("CANCELLED 2030-01-01T09:15:00Z");
        assertThat(available("A1", "A2")).containsExactly(true, true);
        assertThat(owner.get("/api/holds/current").status()).isEqualTo(204);

        ApiResponse again = cancel(owner, hold, revision);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().get("status").asString()).isEqualTo("CANCELLED");

        ApiResponse retry = acquire(owner, request, "A1", "A2");
        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(acquire(other, UUID.randomUUID(), "A1", "A2").status()).as("the seats are free").isEqualTo(201);
    }

    @Test
    void cancelling_an_expired_hold_succeeds_and_leaves_it_expired() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode acquired = acquire(owner, UUID.randomUUID(), "A1").body();
        long hold = acquired.get("id").asLong();
        clock.set(Instant.parse("2030-01-01T09:15:00Z"));

        ApiResponse cancelled = cancel(owner, hold, acquired.get("revision").asInt());

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(storedHold(hold)).isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
    }

    @Test
    void a_hold_expires_exactly_at_its_deadline_and_its_seats_are_free_at_once() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long hold = acquire(owner, UUID.randomUUID(), "A1", "A2").body().get("id").asLong();
        Instant deadline = Instant.parse("2030-01-01T09:15:00Z");

        clock.set(deadline.minusMillis(1));
        assertThat(owner.get("/api/holds/current").body().get("id").asLong()).isEqualTo(hold);
        assertThat(available("A1", "A2")).containsExactly(false, false);
        ApiResponse tooEarly = acquire(other, UUID.randomUUID(), "A2");
        assertThat(tooEarly.status()).isEqualTo(409);
        assertThat(tooEarly.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");

        clock.set(deadline);
        assertThat(owner.get("/api/holds/" + hold).body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(owner.get("/api/holds/current").status()).isEqualTo(204);
        assertThat(available("A1", "A2")).containsExactly(true, true);
        ApiResponse taken = acquire(other, UUID.randomUUID(), "A2");
        assertThat(taken.status()).as("no cleanup needed").isEqualTo(201);
        assertThat(taken.body().get("deadline").asString()).isEqualTo("2030-01-01T09:30:00Z");

        ApiResponse ownersNewHold = acquire(owner, UUID.randomUUID(), "A1");
        assertThat(ownersNewHold.status()).as("an expired Hold no longer counts as the owner's Hold").isEqualTo(201);
        assertThat(storedHold(hold)).as("nothing touched the expired Hold").isEqualTo("ACTIVE 2030-01-01T09:15:00Z");
    }

    @Test
    void other_customers_see_held_seats_only_as_unavailable() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        acquire(owner, UUID.randomUUID(), "A1");

        JsonNode anonymousSeat = api.get("/api/shows/" + show).body().get("seats").get(0);
        JsonNode othersSeat = other.get("/api/shows/" + show).body().get("seats").get(0);

        assertThat(anonymousSeat.get("label").asString()).isEqualTo("A1");
        assertThat(anonymousSeat.get("available").asBoolean()).isFalse();
        assertThat(othersSeat).isEqualTo(anonymousSeat);
        assertThat(anonymousSeat.propertyNames())
                .containsExactlyInAnyOrder("id", "label", "row", "number", "category", "price", "available");
        assertThat(other.get("/api/holds/current").status()).isEqualTo(204);
        assertThat(jdbc.sql("select status from show_seat where id = ?").param(showSeatId(show, "A1"))
                .query(String.class).single()).as("a held ShowSeat is not Sold").isEqualTo("AVAILABLE");
        assertThat(heldLabels(jdbc.sql("select id from hold where customer_id = ?").param(customerId(CUSTOMER_1))
                .query(Long.class).single())).containsExactly("A1");
    }

    @Test
    void the_hold_endpoints_are_documented_in_openapi() {
        JsonNode paths = api.get("/api/docs").body().get("paths");

        assertThat(paths.has("/api/holds")).isTrue();
        assertThat(paths.has("/api/holds/current")).isTrue();
        assertThat(paths.has("/api/holds/{holdId}")).isTrue();
        assertThat(paths.has("/api/holds/{holdId}/cancel")).isTrue();
    }

    // --- helpers -------------------------------------------------------------------------------

    /** The Hold's stored status and deadline, e.g. "ACTIVE 2030-01-01T09:15:00Z". */
    private String storedHold(long hold) {
        return jdbc.sql("select status, deadline from hold where id = ?").param(hold)
                .query((rs, row) -> rs.getString("status") + " " + rs.getTimestamp("deadline").toInstant())
                .single();
    }

    private static void assertInvalid(ApiResponse response, String message) {
        assertThat(response.status()).as(message).isEqualTo(400);
        assertThat(response.body().get("message").asString()).isEqualTo(message);
    }

    private List<Boolean> available(String... labels) {
        JsonNode seats = api.get("/api/shows/" + show).body().get("seats");
        return List.of(labels).stream()
                .map(label -> seats.valueStream().filter(seat -> seat.get("label").asString().equals(label))
                        .findFirst().orElseThrow().get("available").asBoolean())
                .toList();
    }

    private long holdCount(long customer) {
        return jdbc.sql("select count(*) from hold where customer_id = ?").param(customer).query(Long.class).single();
    }

    private long customerId(TestCustomers.Credentials credentials) {
        return jdbc.sql("select id from account where email = ?").param(credentials.email()).query(Long.class).single();
    }

    private static ApiResponse cancel(BrowserSession customer, long hold, int revision) {
        return customer.post("/api/holds/" + hold + "/cancel", Map.of("revision", revision));
    }

    private ApiResponse acquire(BrowserSession customer, UUID requestId, String... labels) {
        return acquireIds(customer, requestId, showSeatIds(show, labels));
    }

    private ApiResponse acquireIds(BrowserSession customer, UUID requestId, List<Long> showSeatIds) {
        return customer.post("/api/holds", Map.of("requestId", requestId.toString(), "showSeatIds", showSeatIds));
    }

    private List<Long> showSeatIds(long show, String... labels) {
        return List.of(labels).stream().map(label -> showSeatId(show, label)).toList();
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

    private List<String> heldLabels(long hold) {
        return jdbc.sql("""
                        select st.label from hold_show_seat hs
                        join show_seat ss on ss.id = hs.show_seat_id join seat st on st.id = ss.seat_id
                        where hs.hold_id = ? order by st.row_label, st.seat_number""")
                .param(hold).query(String.class).list();
    }

    private static List<String> labels(JsonNode hold) {
        return hold.get("seats").valueStream().map(seat -> seat.get("label").asString()).toList();
    }
}

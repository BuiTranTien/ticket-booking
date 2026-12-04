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
import com.ticketbooking.support.Bookings;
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
 * Replacing a Hold's selection over HTTP (ADR 0003, case L-04): atomic, deadline-preserving, and
 * only from the current revision of the Hold.
 */
@IntegrationTest
class HoldReplacementTest {

    private static final String DEADLINE = Bookings.DEFAULT_DEADLINE.toString();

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

    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        show = showId(EVENT_1, VENUE_A);
    }

    @Test
    void replacing_the_selection_reserves_the_new_seats_releases_the_old_ones_and_keeps_the_deadline() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(owner, "A1", "A2").body();
        clock.advance(Duration.ofMinutes(3));

        ApiResponse replaced = replace(owner, hold, showSeatIds(show, "A2", "B5", "B6"));

        assertThat(replaced.status()).isEqualTo(200);
        JsonNode body = replaced.body();
        assertThat(body.get("id").asLong()).isEqualTo(hold.get("id").asLong());
        assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(body.get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(body.get("revision").asInt()).isGreaterThan(hold.get("revision").asInt());
        assertThat(labels(body)).containsExactly("A2", "B5", "B6");
        assertThat(storedHold(hold)).isEqualTo("ACTIVE " + DEADLINE);
        assertThat(heldLabels(hold)).containsExactly("A2", "B5", "B6");
        assertThat(available(show, "A1", "A2", "B5", "B6")).containsExactly(true, false, false, false);
        assertThat(holdCount(CUSTOMER_1)).isEqualTo(1);
    }

    @Test
    void a_hold_can_be_replaced_with_seats_of_another_show_keeping_its_deadline() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(owner, "A1", "A2").body();
        long otherShow = showId(EVENT_2, VENUE_B);
        clock.advance(Duration.ofMinutes(4));

        ApiResponse replaced = replace(owner, hold, showSeatIds(otherShow, "F9", "F10"));

        assertThat(replaced.status()).isEqualTo(200);
        assertThat(replaced.body().get("show").get("id").asLong()).isEqualTo(otherShow);
        assertThat(replaced.body().get("show").get("venueName").asString()).isEqualTo(VENUE_B);
        assertThat(replaced.body().get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(labels(replaced.body())).containsExactly("F9", "F10");
        assertThat(jdbc.sql("select show_id from hold where id = ?").param(hold.get("id").asLong())
                .query(Long.class).single()).isEqualTo(otherShow);
        assertThat(available(show, "A1", "A2")).containsExactly(true, true);
        assertThat(available(otherShow, "F9", "F10")).containsExactly(false, false);
    }

    @Test
    void a_single_seat_is_removed_by_replacing_the_selection_without_it() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(owner, "A1", "A2", "A3").body();

        ApiResponse replaced = replace(owner, hold, showSeatIds(show, "A1", "A3"));

        assertThat(replaced.status()).isEqualTo(200);
        assertThat(labels(replaced.body())).containsExactly("A1", "A3");
        assertThat(heldLabels(hold)).containsExactly("A1", "A3");
        assertThat(available(show, "A1", "A2", "A3")).containsExactly(false, true, false);
    }

    @Test
    void a_replacement_with_an_unavailable_seat_reserves_nothing_and_leaves_the_hold_untouched() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        JsonNode hold = acquire(owner, "A1", "A2").body();
        acquire(other, "B3");

        ApiResponse rejected = replace(owner, hold, showSeatIds(show, "B2", "B3", "B4"));

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");
        assertThat(rejected.body().get("message").asString()).isEqualTo("Some of these seats are no longer available: B3.");
        assertThat(rejected.body().get("unavailableShowSeats").get(0).get("label").asString()).isEqualTo("B3");
        assertUntouched(owner, hold, "A1", "A2");
        assertThat(available(show, "A1", "A2", "B2", "B4")).containsExactly(false, false, true, true);

        long otherShow = showId(EVENT_2, VENUE_B);
        String thirdEmail = UUID.randomUUID() + "@example.test";
        customers.create(thirdEmail);
        customers.signIn(new TestCustomers.Credentials(thirdEmail, TestCustomers.PASSWORD)).post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds",
                showSeatIds(otherShow, "C5")));

        ApiResponse acrossShows = replace(owner, hold, showSeatIds(otherShow, "C4", "C5"));

        assertThat(acrossShows.status()).isEqualTo(409);
        assertThat(acrossShows.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");
        assertUntouched(owner, hold, "A1", "A2");
        assertThat(jdbc.sql("select show_id from hold where id = ?").param(hold.get("id").asLong())
                .query(Long.class).single()).as("the Hold stayed on its Show").isEqualTo(show);
        assertThat(available(otherShow, "C4")).containsExactly(true);
    }

    @Test
    void an_invalid_replacement_is_explained_and_leaves_the_hold_untouched() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(owner, "A1").body();
        long otherShow = showId(EVENT_2, VENUE_A);
        long nonexistent = jdbc.sql("select max(id) + 1 from show_seat").query(Long.class).single();

        assertInvalid(replace(owner, hold, List.of()), "Choose at least one seat.");
        assertInvalid(replace(owner, hold, showSeatIds(show, "B1", "B2", "B3", "B4", "B5", "B6", "B7")),
                "A Hold can have at most 6 seats.");
        assertInvalid(replace(owner, hold, showSeatIds(show, "B1", "B1")), "Each seat can be chosen only once.");
        assertInvalid(replace(owner, hold, List.of(showSeatId(show, "B1"), nonexistent)),
                "Some of these seats do not exist.");
        assertInvalid(replace(owner, hold, List.of(showSeatId(show, "B1"), showSeatId(otherShow, "B2"))),
                "All seats of a Hold must be for the same Show.");
        assertInvalid(replace(owner, hold, showSeatIds(showId(DRAFT, VENUE_B), "A1")),
                "Some of these seats do not exist.");

        assertUntouched(owner, hold, "A1");
    }

    @Test
    void l04_a_replacement_or_cancellation_from_an_old_revision_is_rejected_with_the_current_hold() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode seenByBothTabs = acquire(owner, "A1", "A2").body();
        JsonNode newer = replace(owner, seenByBothTabs, showSeatIds(show, "A3")).body();

        ApiResponse staleReplacement = replace(owner, seenByBothTabs, showSeatIds(show, "A1", "A2", "A4"));
        ApiResponse staleCancellation = cancel(owner, seenByBothTabs);

        for (ApiResponse stale : List.of(staleReplacement, staleCancellation)) {
            assertThat(stale.status()).isEqualTo(409);
            assertThat(stale.body().get("reason").asString()).isEqualTo("STALE_HOLD");
            assertThat(stale.body().get("message").asString())
                    .isEqualTo("Your Hold was changed in another tab or device. Review it and try again.");
            JsonNode current = stale.body().get("hold");
            assertThat(current.get("revision").asInt()).isEqualTo(newer.get("revision").asInt());
            assertThat(current.get("status").asString()).isEqualTo("ACTIVE");
            assertThat(labels(current)).containsExactly("A3");
        }
        assertUntouched(owner, newer, "A3");
        assertThat(available(show, "A1", "A2", "A4")).containsExactly(true, true, true);

        ApiResponse cancelled = cancel(owner, newer);
        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancel(owner, seenByBothTabs).body().get("status").asString())
                .as("cancelling a cancelled Hold stays harmless from any revision").isEqualTo("CANCELLED");
    }

    @Test
    void an_expired_hold_cannot_be_replaced_judged_by_the_clock_when_the_change_is_processed() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(owner, "A1").body();

        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        JsonNode replaced = replace(owner, hold, showSeatIds(show, "A2")).body();
        assertThat(replaced.get("status").asString()).as("1 ms before the deadline").isEqualTo("ACTIVE");

        clock.set(Instant.parse(DEADLINE));
        ApiResponse rejected = replace(owner, replaced, showSeatIds(show, "A3"));

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("HOLD_NOT_ACTIVE");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("Your Hold has expired. Hold seats again to continue.");
        assertThat(rejected.body().get("hold").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(heldLabels(hold)).containsExactly("A2");
        assertThat(storedHold(hold)).isEqualTo("ACTIVE " + DEADLINE);
        assertThat(available(show, "A1", "A2", "A3")).containsExactly(true, true, true);
    }

    @Test
    void a_cancelled_hold_cannot_be_replaced() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(owner, "A1").body();
        JsonNode cancelled = cancel(owner, hold).body();

        ApiResponse rejected = replace(owner, cancelled, showSeatIds(show, "A2"));

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("HOLD_NOT_ACTIVE");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("Your Hold was cancelled. Hold seats again to continue.");
        assertThat(rejected.body().get("hold").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(storedHold(hold)).isEqualTo("CANCELLED " + DEADLINE);
        assertThat(heldLabels(hold)).containsExactly("A1");
        assertThat(available(show, "A1", "A2")).containsExactly(true, true);
    }

    @Test
    void retrying_the_original_acquisition_after_a_replacement_returns_the_hold_as_it_is_now() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        UUID request = UUID.randomUUID();
        List<Long> original = showSeatIds(show, "A1", "A2");
        JsonNode hold = owner.post("/api/holds", Map.of("requestId", request.toString(), "showSeatIds", original)).body();
        replace(owner, hold, showSeatIds(show, "A3"));

        ApiResponse retry = owner.post("/api/holds", Map.of("requestId", request.toString(), "showSeatIds", original));

        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body().get("id").asLong()).isEqualTo(hold.get("id").asLong());
        assertThat(retry.body().get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(labels(retry.body())).containsExactly("A3");
        assertThat(heldLabels(hold)).containsExactly("A3");
        assertThat(holdCount(CUSTOMER_1)).isEqualTo(1);
    }

    @Test
    void another_customers_hold_and_a_nonexistent_hold_cannot_be_replaced_and_are_the_same_not_found() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        JsonNode hold = acquire(owner, "A1").body();
        int revision = hold.get("revision").asInt();
        List<Long> b1 = showSeatIds(show, "B1");

        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers((as, id) -> replace(as, id, revision, b1),
                owner, other, hold.get("id").asLong(), hold.get("id").asLong() + 1000);

        assertThat(own.body().get("revision").asInt()).as("only the owner's replacement changed the Hold")
                .isEqualTo(revision + 1);
        assertThat(heldLabels(hold)).containsExactly("B1");
        assertThat(holdCount(CUSTOMER_2)).isZero();
    }

    @Test
    void the_replacement_endpoint_is_documented_in_openapi() {
        assertThat(api.get("/api/docs").body().get("paths").has("/api/holds/{holdId}/replace")).isTrue();
    }

    // --- helpers -------------------------------------------------------------------------------

    /** The Hold still has exactly {@code labels}, its revision and its original deadline. */
    private void assertUntouched(BrowserSession owner, JsonNode hold, String... labels) {
        JsonNode current = owner.get("/api/holds/" + hold.get("id").asLong()).body();
        assertThat(current.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(current.get("revision").asInt()).isEqualTo(hold.get("revision").asInt());
        assertThat(current.get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(labels(current)).containsExactly(labels);
        assertThat(heldLabels(hold)).containsExactly(labels);
        assertThat(storedHold(hold)).isEqualTo("ACTIVE " + DEADLINE);
        assertThat(holdCount(CUSTOMER_1)).isEqualTo(1);
    }

    private static void assertInvalid(ApiResponse response, String message) {
        assertThat(response.status()).as(message).isEqualTo(400);
        assertThat(response.body().get("message").asString()).isEqualTo(message);
    }

    private static ApiResponse cancel(BrowserSession customer, JsonNode hold) {
        return customer.post("/api/holds/" + hold.get("id").asLong() + "/cancel",
                Map.of("revision", hold.get("revision").asInt()));
    }

    private ApiResponse acquire(BrowserSession customer, String... labels) {
        return customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds(show, labels)));
    }

    private static ApiResponse replace(BrowserSession customer, JsonNode hold, List<Long> showSeatIds) {
        return replace(customer, hold.get("id").asLong(), hold.get("revision").asInt(), showSeatIds);
    }

    private static ApiResponse replace(BrowserSession customer, long hold, int revision, List<Long> showSeatIds) {
        return customer.post("/api/holds/" + hold + "/replace",
                Map.of("revision", revision, "showSeatIds", showSeatIds));
    }

    /** The Hold's stored status and deadline, e.g. "ACTIVE 2030-01-01T09:15:00Z". */
    private String storedHold(JsonNode hold) {
        return jdbc.sql("select status, deadline from hold where id = ?").param(hold.get("id").asLong())
                .query((rs, row) -> rs.getString("status") + " " + rs.getTimestamp("deadline").toInstant())
                .single();
    }

    private List<Boolean> available(long show, String... labels) {
        JsonNode seats = api.get("/api/shows/" + show).body().get("seats");
        return List.of(labels).stream()
                .map(label -> seats.valueStream().filter(seat -> seat.get("label").asString().equals(label))
                        .findFirst().orElseThrow().get("available").asBoolean())
                .toList();
    }

    private long holdCount(TestCustomers.Credentials customer) {
        return jdbc.sql("select count(*) from hold h join account c on c.id = h.customer_id where c.email = ?")
                .param(customer.email()).query(Long.class).single();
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

    private List<String> heldLabels(JsonNode hold) {
        return jdbc.sql("""
                        select st.label from hold_show_seat hs
                        join show_seat ss on ss.id = hs.show_seat_id join seat st on st.id = ss.seat_id
                        where hs.hold_id = ? order by st.row_label, st.seat_number""")
                .param(hold.get("id").asLong()).query(String.class).list();
    }

    private static List<String> labels(JsonNode hold) {
        return hold.get("seats").valueStream().map(seat -> seat.get("label").asString()).toList();
    }
}

package com.ticketbooking.order;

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
 * Checkout over HTTP (ADR 0004): the Customer's current, unexpired Hold becomes a Pending Order
 * with the same ShowSeats, the same deadline and locked prices (cases K-01 to K-03, E-01, E-07).
 */
@IntegrationTest
class CheckoutTest {

    /** The deadline of every Hold acquired at the default instant of the test Clock. */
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
    SqlInvariants invariants;

    @Autowired
    JdbcClient jdbc;

    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        show = showId(EVENT_1, VENUE_A);
    }

    @Test
    void k01_checkout_turns_the_hold_into_a_pending_order_with_its_seats_deadline_and_locked_prices() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(customer, "A1", "A2", "C3");
        clock.advance(Duration.ofMinutes(2));

        ApiResponse response = checkout(customer, hold);

        assertThat(response.status()).isEqualTo(201);
        JsonNode order = response.body();
        long id = order.get("id").asLong();
        assertThat(response.headers().firstValue("Location")).hasValue("/api/orders/" + id);
        assertThat(order.get("status").asString()).isEqualTo("PENDING");
        assertThat(order.get("deadline").asString()).as("checkout never extends the deadline").isEqualTo(DEADLINE);
        assertThat(order.get("serverTime").asString()).isEqualTo("2030-01-01T09:02:00Z");
        assertThat(order.get("show").get("id").asLong()).isEqualTo(show);
        assertThat(order.get("show").get("eventName").asString()).isEqualTo(EVENT_1);
        assertThat(labels(order)).containsExactly("A1", "A2", "C3");
        assertThat(prices(order)).containsExactly(250_000L, 250_000L, 150_000L);
        assertThat(order.get("total").asLong()).isEqualTo(650_000);

        assertThat(storedOrder(id)).isEqualTo("PENDING 650000 " + DEADLINE);
        assertThat(jdbc.sql("select hold_id from customer_order where id = ?").param(id).query(Long.class).single())
                .isEqualTo(hold.get("id").asLong());
        assertThat(orderedSeats(id)).containsExactly("A1 250000", "A2 250000", "C3 150000");

        // Prices are fixed after Show creation in the demo; a change made anyway never reaches the Order.
        jdbc.sql("update show_seat set price = price * 2 where show_id = ?").param(show).update();
        JsonNode reloaded = customer.get("/api/orders/" + id).body();
        assertThat(prices(reloaded)).as("locked at Order creation").containsExactly(250_000L, 250_000L, 150_000L);
        assertThat(reloaded.get("total").asLong()).isEqualTo(650_000);
    }

    @Test
    void a_hold_on_a_show_that_has_started_can_still_be_checked_out_before_its_deadline() {
        Instant startsAt = Instant.parse(api.get("/api/shows/" + show).body().get("startsAt").asString());
        clock.set(startsAt.minus(Duration.ofMinutes(1)));
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(customer, "A1");

        clock.set(startsAt);
        ApiResponse response = checkout(customer, hold);

        assertThat(response.status()).as("the Sales Cutoff stops new Holds, not checkout").isEqualTo(201);
        assertThat(response.body().get("status").asString()).isEqualTo("PENDING");
        assertThat(response.body().get("deadline").asString()).isEqualTo(hold.get("deadline").asString());
        assertThat(storedOrder(response.body().get("id").asLong()))
                .isEqualTo("PENDING 250000 " + hold.get("deadline").asString());
    }

    @Test
    void the_order_endpoints_are_documented_in_openapi() {
        JsonNode paths = api.get("/api/docs").body().get("paths");

        assertThat(paths.has("/api/orders")).isTrue();
        assertThat(paths.has("/api/orders/current")).isTrue();
        assertThat(paths.has("/api/orders/{orderId}")).isTrue();
        assertThat(paths.has("/api/orders/{orderId}/cancel")).isTrue();
    }

    @Test
    void k02_retrying_checkout_returns_the_same_order_and_creates_no_other() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        BrowserSession otherTab = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(customer, "A1", "A2");
        long id = checkout(customer, hold).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(1));

        for (ApiResponse retry : List.of(checkout(customer, hold), checkout(otherTab, hold))) {
            assertThat(retry.status()).isEqualTo(200);
            assertThat(retry.body().get("id").asLong()).isEqualTo(id);
            assertThat(retry.body().get("status").asString()).isEqualTo("PENDING");
            assertThat(retry.body().get("deadline").asString()).isEqualTo(DEADLINE);
            assertThat(labels(retry.body())).containsExactly("A1", "A2");
        }
        assertThat(orderCount(hold)).as("one Order per Hold").isEqualTo(1);
        assertThat(storedOrder(id)).isEqualTo("PENDING 500000 " + DEADLINE);
    }

    @Test
    void the_order_is_shown_with_its_countdown_after_a_reload_and_is_hidden_from_other_customers() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long id = checkout(owner, acquire(owner, "A1")).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(3));

        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(
                (as, order) -> as.get("/api/orders/" + order), owner, other, id, id + 1000);

        assertThat(own.status()).isEqualTo(200);
        assertThat(own.body().get("id").asLong()).isEqualTo(id);
        assertThat(own.body().get("status").asString()).isEqualTo("PENDING");
        assertThat(own.body().get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(own.body().get("serverTime").asString()).isEqualTo("2030-01-01T09:03:00Z");
        assertThat(own.body().get("total").asLong()).isEqualTo(250_000);
        assertThat(storedOrder(id)).isEqualTo("PENDING 250000 " + DEADLINE);
    }

    @Test
    void checking_out_another_customers_hold_is_the_same_not_found_as_an_unknown_hold() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        JsonNode hold = acquire(owner, "A1");
        long holdId = hold.get("id").asLong();
        int revision = hold.get("revision").asInt();

        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.post("/api/orders", Map.of("holdId", id, "revision", revision)),
                owner, other, holdId, holdId + 1000);

        assertThat(own.status()).isEqualTo(201);
        assertThat(jdbc.sql("select customer_id from customer_order").query(Long.class).list())
                .as("only the owner's checkout created an Order").containsExactly(customerId(CUSTOMER_1));
    }

    @Test
    void e01_checkout_of_an_expired_hold_fails_clearly_and_creates_no_order() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode expired = acquire(customer, "A1");
        JsonNode justInTime = acquire(customers.signIn(CUSTOMER_2), "A2");

        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        assertThat(checkout(customers.signIn(CUSTOMER_2), justInTime).status()).as("1 ms before the deadline")
                .isEqualTo(201);

        clock.set(Instant.parse(DEADLINE));
        ApiResponse rejected = checkout(customer, expired);

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("HOLD_NOT_ACTIVE");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("Your Hold has expired. Hold seats again to continue.");
        assertThat(rejected.body().get("hold").get("id").asLong()).isEqualTo(expired.get("id").asLong());
        assertThat(rejected.body().get("hold").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(orderCount(expired)).isZero();
        assertThat(available("A1")).containsExactly(true);
        invariants.assertSatisfied();
    }

    @Test
    void checkout_of_a_cancelled_hold_fails_and_creates_no_order() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(customer, "A1");
        customer.post("/api/holds/" + hold.get("id").asLong() + "/cancel", Map.of("revision", hold.get("revision").asInt()));

        ApiResponse rejected = checkout(customer, hold);

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("HOLD_NOT_ACTIVE");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("Your Hold was cancelled. Hold seats again to continue.");
        assertThat(rejected.body().get("hold").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(orderCount(hold)).isZero();
    }

    @Test
    void checkout_from_a_stale_revision_is_rejected_with_the_hold_as_it_is_now() {
        BrowserSession staleTab = customers.signIn(CUSTOMER_1);
        BrowserSession otherTab = customers.signIn(CUSTOMER_1);
        JsonNode seen = acquire(staleTab, "A1", "A2");
        ApiResponse replaced = otherTab.post("/api/holds/" + seen.get("id").asLong() + "/replace",
                Map.of("revision", seen.get("revision").asInt(), "showSeatIds", showSeatIds(show, "A1")));
        assertThat(replaced.status()).isEqualTo(200);

        ApiResponse rejected = checkout(staleTab, seen);

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("STALE_HOLD");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("Your Hold was changed in another tab or device. Review it and try again.");
        assertThat(rejected.body().get("hold").get("revision").asInt()).isEqualTo(2);
        assertThat(labels(rejected.body().get("hold"))).containsExactly("A1");
        assertThat(orderCount(seen)).isZero();

        assertThat(checkout(staleTab, rejected.body().get("hold")).status()).as("from the current revision")
                .isEqualTo(201);
    }

    @Test
    void e07_a_pending_order_expires_at_the_hold_deadline_and_retrying_checkout_then_returns_it_as_expired() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        JsonNode hold = acquire(owner, "A1", "A2");
        long id = checkout(owner, hold).body().get("id").asLong();

        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        assertThat(available("A1", "A2")).containsExactly(false, false);
        ApiResponse tooEarly = acquireIds(other, showSeatIds(show, "A2"));
        assertThat(tooEarly.status()).isEqualTo(409);
        assertThat(tooEarly.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");

        clock.set(Instant.parse(DEADLINE));
        assertThat(owner.get("/api/orders/" + id).body().get("status").asString()).isEqualTo("EXPIRED");
        ApiResponse retry = checkout(owner, hold);
        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body().get("id").asLong()).isEqualTo(id);
        assertThat(retry.body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(retry.body().get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(orderCount(hold)).isEqualTo(1);

        assertThat(available("A1", "A2")).as("no cleanup needed").containsExactly(true, true);
        assertThat(acquireIds(other, showSeatIds(show, "A1", "A2")).status()).isEqualTo(201);
        assertThat(storedOrder(id)).as("nothing touched the expired Order").isEqualTo("PENDING 500000 " + DEADLINE);
        invariants.assertSatisfied();
    }

    @Test
    void a_pending_order_keeps_the_customers_single_reservation_slot_occupied() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode hold = acquire(customer, "A1");
        long id = checkout(customer, hold).body().get("id").asLong();
        long otherShow = showId(EVENT_2, VENUE_B);

        ApiResponse sameShow = acquireIds(customer, showSeatIds(show, "A5"));
        ApiResponse acrossShows = acquireIds(customer, showSeatIds(otherShow, "A1"));
        for (ApiResponse conflict : List.of(sameShow, acrossShows)) {
            assertThat(conflict.status()).isEqualTo(409);
            assertThat(conflict.body().get("reason").asString()).isEqualTo("ORDER_PENDING");
            assertThat(conflict.body().get("message").asString())
                    .isEqualTo("You already have a Pending Order. Pay for it or cancel it before holding other seats.");
            assertThat(conflict.body().get("orderId").asLong()).isEqualTo(id);
        }

        ApiResponse replace = customer.post("/api/holds/" + hold.get("id").asLong() + "/replace",
                Map.of("revision", hold.get("revision").asInt(), "showSeatIds", showSeatIds(show, "A5")));
        assertThat(replace.status()).isEqualTo(409);
        assertThat(replace.body().get("reason").asString()).isEqualTo("HOLD_NOT_ACTIVE");
        assertThat(replace.body().get("message").asString())
                .isEqualTo("Your Hold has been checked out. Continue with your Order.");
        assertThat(replace.body().get("hold").get("status").asString()).isEqualTo("CHECKED_OUT");
        assertThat(replace.body().get("hold").get("orderId").asLong()).isEqualTo(id);

        ApiResponse cancelHold = customer.post("/api/holds/" + hold.get("id").asLong() + "/cancel",
                Map.of("revision", hold.get("revision").asInt()));
        assertThat(cancelHold.status()).as("a checked-out Hold is returned unchanged").isEqualTo(200);
        assertThat(cancelHold.body().get("status").asString()).isEqualTo("CHECKED_OUT");

        assertThat(customer.get("/api/holds/current").status()).as("the Hold now lives on as its Order").isEqualTo(204);
        ApiResponse current = customer.get("/api/orders/current");
        assertThat(current.status()).isEqualTo(200);
        assertThat(current.body().get("id").asLong()).isEqualTo(id);
        assertThat(storedOrder(id)).isEqualTo("PENDING 250000 " + DEADLINE);
        assertThat(jdbc.sql("select count(*) from hold where customer_id = ?").param(customerId(CUSTOMER_1))
                .query(Long.class).single()).isEqualTo(1);
        assertThat(available("A1", "A5")).containsExactly(false, true);

        clock.set(Instant.parse(DEADLINE));
        assertThat(customer.get("/api/orders/current").status()).as("an Expired Order frees the slot").isEqualTo(204);
        assertThat(acquireIds(customer, showSeatIds(show, "A5")).status()).isEqualTo(201);
    }

    @Test
    void k03_cancelling_a_pending_order_releases_its_seats_at_once_and_repeating_it_is_harmless() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        JsonNode hold = acquire(owner, "A1", "A2");
        long id = checkout(owner, hold).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(1));

        ApiResponse cancelled = OwnershipIsolation.assertHiddenFromOthers(
                (as, order) -> as.post("/api/orders/" + order + "/cancel", null), owner, other, id, id + 1000);

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("id").asLong()).isEqualTo(id);
        assertThat(cancelled.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.body().get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(storedOrder(id)).isEqualTo("CANCELLED 500000 " + DEADLINE);
        assertThat(available("A1", "A2")).containsExactly(true, true);
        assertThat(owner.get("/api/orders/current").status()).isEqualTo(204);

        ApiResponse again = owner.post("/api/orders/" + id + "/cancel", null);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().get("status").asString()).isEqualTo("CANCELLED");

        ApiResponse retry = checkout(owner, hold);
        assertThat(retry.status()).as("a retried checkout never revives the Order").isEqualTo(200);
        assertThat(retry.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(orderCount(hold)).isEqualTo(1);

        assertThat(acquireIds(other, showSeatIds(show, "A1")).status()).as("the seats are free").isEqualTo(201);
        assertThat(acquireIds(owner, showSeatIds(show, "A2")).status()).as("the slot is free").isEqualTo(201);
    }

    @Test
    void cancelling_an_expired_order_succeeds_and_leaves_it_expired() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        long id = checkout(owner, acquire(owner, "A1")).body().get("id").asLong();
        clock.set(Instant.parse(DEADLINE));

        ApiResponse cancelled = owner.post("/api/orders/" + id + "/cancel", null);

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(storedOrder(id)).isEqualTo("PENDING 250000 " + DEADLINE);
    }

    // --- helpers -------------------------------------------------------------------------------

    private ApiResponse acquireIds(BrowserSession customer, List<Long> showSeatIds) {
        return customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds));
    }

    private List<Boolean> available(String... labels) {
        JsonNode seats = api.get("/api/shows/" + show).body().get("seats");
        return List.of(labels).stream()
                .map(label -> seats.valueStream().filter(seat -> seat.get("label").asString().equals(label))
                        .findFirst().orElseThrow().get("available").asBoolean())
                .toList();
    }

    private long orderCount(JsonNode hold) {
        return jdbc.sql("select count(*) from customer_order where hold_id = ?").param(hold.get("id").asLong())
                .query(Long.class).single();
    }

    private long customerId(TestCustomers.Credentials credentials) {
        return jdbc.sql("select id from account where email = ?").param(credentials.email()).query(Long.class).single();
    }

    private ApiResponse checkout(BrowserSession customer, JsonNode hold) {
        return customer.post("/api/orders",
                Map.of("holdId", hold.get("id").asLong(), "revision", hold.get("revision").asInt()));
    }

    /** Acquires a Hold on these seats of {@link #show} and returns it. */
    private JsonNode acquire(BrowserSession customer, String... labels) {
        ApiResponse response = customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds(show, labels)));
        assertThat(response.status()).as("acquiring %s", List.of(labels)).isEqualTo(201);
        return response.body();
    }

    /** The Order's stored status, total and deadline, e.g. "PENDING 650000 2030-01-01T09:15:00Z". */
    private String storedOrder(long order) {
        return jdbc.sql("select status, total, deadline from customer_order where id = ?").param(order)
                .query((rs, row) -> rs.getString("status") + " " + rs.getLong("total") + " "
                        + rs.getTimestamp("deadline").toInstant())
                .single();
    }

    /** The Order's ShowSeats with their locked prices, e.g. "A1 250000", in seat-map order. */
    private List<String> orderedSeats(long order) {
        return jdbc.sql("""
                        select st.label, os.price from order_show_seat os
                        join show_seat ss on ss.id = os.show_seat_id join seat st on st.id = ss.seat_id
                        where os.order_id = ? order by st.row_label, st.seat_number""")
                .param(order).query((rs, row) -> rs.getString("label") + " " + rs.getLong("price")).list();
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

    private static List<String> labels(JsonNode order) {
        return order.get("seats").valueStream().map(seat -> seat.get("label").asString()).toList();
    }

    private static List<Long> prices(JsonNode order) {
        return order.get("seats").valueStream().map(seat -> seat.get("price").asLong()).toList();
    }
}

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
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Order history over HTTP: the signed-in Customer's own Orders in every status, newest first, one
 * page at a time and optionally filtered by status. Expired is judged by the server Clock at the
 * deadline, never by a stored state.
 */
@IntegrationTest
class OrderHistoryTest {

    /** The Hold duration: an Order's deadline is this long after its Hold was acquired. */
    private static final Duration HOLD = Bookings.HOLD_DURATION;

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApiClient api;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
    }

    @Test
    void h01_the_history_lists_the_customers_own_orders_in_every_status_newest_first() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long firstShow = showId(EVENT_1, VENUE_A);
        long secondShow = showId(EVENT_2, VENUE_B);

        Instant paidAt = clock.instant().plusSeconds(30);
        long paid = checkout(owner, firstShow, "A1", "C3");
        clock.set(paidAt);
        pay(owner, paid);
        clock.advance(Duration.ofMinutes(1));
        long cancelled = checkout(owner, secondShow, "B4");
        Instant cancelledAt = clock.instant().plusSeconds(10);
        clock.set(cancelledAt);
        assertThat(owner.post("/api/orders/" + cancelled + "/cancel", null).status()).isEqualTo(200);
        clock.advance(Duration.ofMinutes(1));
        Instant expiredCreatedAt = clock.instant();
        long expired = checkout(owner, firstShow, "A5");
        clock.advance(HOLD);
        // Past the 15-minute access tokens: refresh, as the browser app does.
        assertThat(owner.refresh().status()).isEqualTo(200);
        assertThat(other.refresh().status()).isEqualTo(200);
        long pending = checkout(owner, secondShow, "A1", "A2", "A3");
        long othersOrder = checkout(other, firstShow, "E8");

        ApiResponse response = owner.get("/api/orders");

        assertThat(response.status()).isEqualTo(200);
        JsonNode page = response.body();
        assertThat(ids(page)).as("only the owner's Orders, newest first")
                .containsExactly(pending, expired, cancelled, paid)
                .doesNotContain(othersOrder);
        assertThat(statuses(page)).containsExactly("PENDING", "EXPIRED", "CANCELLED", "PAID");
        assertThat(page.get("page").asInt()).isZero();
        assertThat(page.get("totalItems").asInt()).isEqualTo(4);
        assertThat(page.get("totalPages").asInt()).isEqualTo(1);
        assertThat(page.get("serverTime").asString()).isEqualTo(clock.instant().toString());

        JsonNode paidEntry = page.get("items").get(3);
        assertThat(paidEntry.get("show").get("id").asLong()).isEqualTo(firstShow);
        assertThat(paidEntry.get("show").get("eventName").asString()).isEqualTo(EVENT_1);
        assertThat(paidEntry.get("show").get("venueName").asString()).isEqualTo(VENUE_A);
        assertThat(paidEntry.get("show").get("venueTimeZone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(paidEntry.get("show").get("startsAt").asString()).isEqualTo(startsAt(firstShow));
        assertThat(paidEntry.get("seatCount").asInt()).isEqualTo(2);
        assertThat(paidEntry.get("total").asLong()).as("one Premium and one Standard seat at Event 1")
                .isEqualTo(storedTotal(paid));
        assertThat(paidEntry.get("createdAt").asString()).isEqualTo(MutableClock.DEFAULT_INSTANT.toString());
        assertThat(paidEntry.get("paidAt").asString()).as("when it was paid").isEqualTo(paidAt.toString());
        assertThat(paidEntry.get("cancelledAt").isNull()).isTrue();

        JsonNode cancelledEntry = page.get("items").get(2);
        assertThat(cancelledEntry.get("show").get("eventName").asString()).isEqualTo(EVENT_2);
        assertThat(cancelledEntry.get("show").get("venueName").asString()).isEqualTo(VENUE_B);
        assertThat(cancelledEntry.get("seatCount").asInt()).isEqualTo(1);
        assertThat(cancelledEntry.get("cancelledAt").asString()).as("when it was cancelled")
                .isEqualTo(cancelledAt.toString());
        assertThat(cancelledEntry.get("paidAt").isNull()).isTrue();

        JsonNode expiredEntry = page.get("items").get(1);
        assertThat(expiredEntry.get("createdAt").asString()).isEqualTo(expiredCreatedAt.toString());
        assertThat(expiredEntry.get("deadline").asString()).as("it expired at its deadline")
                .isEqualTo(expiredCreatedAt.plus(HOLD).toString());
        assertThat(expiredEntry.get("paidAt").isNull()).isTrue();
        assertThat(expiredEntry.get("cancelledAt").isNull()).isTrue();

        assertThat(page.get("items").get(0).get("seatCount").asInt()).isEqualTo(3);
        assertThat(page.toString()).as("nothing personal and no Ticket code in the history")
                .doesNotContain(CUSTOMER_1.email()).doesNotContain(storedCodes().toArray(String[]::new));

        assertThat(ids(other.get("/api/orders").body())).as("the other Customer sees only their own")
                .containsExactly(othersOrder);
    }

    @Test
    void h02_a_pending_order_is_listed_as_expired_from_its_deadline_without_anything_having_touched_it() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        long order = checkout(owner, showId(EVENT_1, VENUE_A), "A1");
        Instant deadline = MutableClock.DEFAULT_INSTANT.plus(HOLD);

        clock.set(deadline.minusNanos(1000));
        assertThat(statuses(owner.get("/api/orders").body())).as("1 µs before the deadline").containsExactly("PENDING");

        clock.set(deadline);
        JsonNode atTheDeadline = owner.get("/api/orders").body();
        assertThat(statuses(atTheDeadline)).as("exactly at the deadline").containsExactly("EXPIRED");
        assertThat(atTheDeadline.get("items").get(0).get("deadline").asString()).isEqualTo(deadline.toString());
        assertThat(jdbc.sql("select status from customer_order where id = ?").param(order).query(String.class).single())
                .as("nothing stored the expiry").isEqualTo("PENDING");
    }

    @Test
    void h03_the_status_filter_returns_only_orders_in_that_status_with_expired_judged_at_the_deadline() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        long show = showId(EVENT_1, VENUE_A);
        long paid = checkout(owner, show, "A1");
        pay(owner, paid);
        clock.advance(Duration.ofMinutes(1));
        long cancelled = checkout(owner, show, "A2");
        owner.post("/api/orders/" + cancelled + "/cancel", null);
        clock.advance(Duration.ofMinutes(1));
        long firstExpired = checkout(owner, show, "A3");
        clock.advance(HOLD);
        // Past the 15-minute access tokens: refresh, as the browser app does.
        assertThat(owner.refresh().status()).isEqualTo(200);
        long secondExpired = checkout(owner, show, "A4");
        Instant secondDeadline = clock.instant().plus(HOLD);
        checkout(customers.signIn(CUSTOMER_2), show, "B1");

        clock.set(secondDeadline.minusNanos(1000));
        assertThat(ids(filtered(owner, "PENDING"))).as("1 µs before its deadline, still Pending")
                .containsExactly(secondExpired);
        assertThat(ids(filtered(owner, "EXPIRED"))).containsExactly(firstExpired);

        clock.set(secondDeadline);
        long pending = checkout(owner, show, "A5");

        assertThat(ids(filtered(owner, "PAID"))).containsExactly(paid);
        assertThat(ids(filtered(owner, "CANCELLED"))).containsExactly(cancelled);
        JsonNode expired = filtered(owner, "EXPIRED");
        assertThat(ids(expired)).as("expired at their deadlines, newest first")
                .containsExactly(secondExpired, firstExpired);
        assertThat(expired.get("totalItems").asInt()).as("counts only the matching Orders").isEqualTo(2);
        assertThat(ids(filtered(owner, "PENDING"))).containsExactly(pending);
        assertThat(ids(owner.get("/api/orders").body())).as("no filter: every status")
                .containsExactly(pending, secondExpired, firstExpired, cancelled, paid);
        assertThat(owner.get("/api/orders?status=SOLD").status()).as("an unknown status").isEqualTo(400);
    }

    @Test
    void h04_the_history_comes_one_page_at_a_time_newest_first() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        long show = showId(EVENT_1, VENUE_A);
        List<Long> created = new ArrayList<>();
        for (String label : List.of("A1", "A2", "A3", "A4", "A5")) {
            long order = checkout(owner, show, label);
            owner.post("/api/orders/" + order + "/cancel", null);
            created.addFirst(order);
            clock.advance(Duration.ofMinutes(1));
        }

        JsonNode first = page(owner, "?size=2");
        JsonNode second = page(owner, "?size=2&page=1");
        JsonNode third = page(owner, "?size=2&page=2");
        JsonNode beyond = page(owner, "?size=2&page=3");

        assertThat(ids(first)).containsExactlyElementsOf(created.subList(0, 2));
        assertThat(ids(second)).containsExactlyElementsOf(created.subList(2, 4));
        assertThat(ids(third)).containsExactlyElementsOf(created.subList(4, 5));
        assertThat(ids(beyond)).isEmpty();
        for (JsonNode page : List.of(first, second, third, beyond)) {
            assertThat(page.get("size").asInt()).isEqualTo(2);
            assertThat(page.get("totalItems").asInt()).isEqualTo(5);
            assertThat(page.get("totalPages").asInt()).isEqualTo(3);
        }
        assertThat(third.get("page").asInt()).isEqualTo(2);
        assertThat(page(owner, "").get("size").asInt()).as("ten a page by default").isEqualTo(10);
        assertThat(page(owner, "?size=50").get("items").size()).isEqualTo(5);

        assertThat(owner.get("/api/orders?page=-1").status()).isEqualTo(400);
        assertThat(owner.get("/api/orders?size=0").status()).isEqualTo(400);
        assertThat(owner.get("/api/orders?size=51").status()).as("at most 50 a page").isEqualTo(400);
    }

    @Test
    void a_customer_without_orders_has_an_empty_history() {
        JsonNode page = page(customers.signIn(CUSTOMER_1), "");

        assertThat(page.get("items").isEmpty()).isTrue();
        assertThat(page.get("totalItems").asInt()).isZero();
        assertThat(page.get("totalPages").asInt()).isZero();
    }

    @Test
    void h01_the_history_requires_signing_in() {
        assertThat(api.get("/api/orders").status()).isEqualTo(401);
        assertThat(api.get("/api/orders?status=PAID").status()).isEqualTo(401);
    }

    @Test
    void a02_the_order_and_tickets_screens_the_history_links_to_are_hidden_from_other_customers() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long show = showId(EVENT_1, VENUE_A);
        long paid = checkout(owner, show, "A1");
        pay(owner, paid);
        long pending = checkout(owner, show, "A2");
        assertThat(ids(owner.get("/api/orders").body())).containsExactly(pending, paid);
        assertThat(ids(other.get("/api/orders").body())).as("another Customer's history").isEmpty();

        OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/orders/" + id), owner, other, pending, paid + 1000);
        ApiResponse tickets = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/orders/" + id + "/tickets"), owner, other, paid, paid + 1000);
        assertThat(tickets.body().get("tickets").size()).isEqualTo(1);
    }

    @Test
    void the_history_is_documented_in_openapi() {
        JsonNode history = api.get("/api/docs").body().get("paths").get("/api/orders").get("get");

        assertThat(history).isNotNull();
        assertThat(history.get("parameters").valueStream().map(parameter -> parameter.get("name").asString()))
                .contains("status", "page", "size");
    }

    // --- helpers -------------------------------------------------------------------------------

    private static JsonNode page(BrowserSession customer, String query) {
        ApiResponse response = customer.get("/api/orders" + query);
        assertThat(response.status()).as("GET /api/orders" + query).isEqualTo(200);
        return response.body();
    }

    private static JsonNode filtered(BrowserSession customer, String status) {
        ApiResponse response = customer.get("/api/orders?status=" + status);
        assertThat(response.status()).as("GET /api/orders?status=" + status).isEqualTo(200);
        assertThat(statuses(response.body())).as("only %s Orders", status).containsOnly(status);
        return response.body();
    }

    private static List<Long> ids(JsonNode page) {
        return page.get("items").valueStream().map(order -> order.get("id").asLong()).toList();
    }

    private static List<String> statuses(JsonNode page) {
        return page.get("items").valueStream().map(order -> order.get("status").asString()).toList();
    }

    /** Holds these seats of {@code show}, checks them out and returns the Pending Order's id. */
    private long checkout(BrowserSession customer, long show, String... labels) {
        ApiResponse hold = customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds(show, labels)));
        assertThat(hold.status()).as("holding %s", List.of(labels)).isEqualTo(201);
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.body().get("id").asLong(), "revision", hold.body().get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        return order.body().get("id").asLong();
    }

    /** Pays the Pending Order successfully. */
    private void pay(BrowserSession customer, long order) {
        ApiResponse attempt = customer.post("/api/orders/" + order + "/payment-attempts", null);
        assertThat(attempt.status()).as("starting to pay").isEqualTo(201);
        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt.body().get("id").asLong() + "/confirm",
                Map.of("outcome", "SUCCESS"));
        assertThat(paid.status()).as("paying").isEqualTo(200);
    }

    private long storedTotal(long order) {
        return jdbc.sql("select total from customer_order where id = ?").param(order).query(Long.class).single();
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

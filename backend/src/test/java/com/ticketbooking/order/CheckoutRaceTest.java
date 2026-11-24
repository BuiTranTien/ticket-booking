package com.ticketbooking.order;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.Race;
import com.ticketbooking.support.Race.Outcomes;
import com.ticketbooking.support.TestCustomers;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Checkout under concurrency (case K-02, ADR 0004): the whole reservation moves from the Hold to
 * its Order at once, and each Hold creates at most one Order. {@value Race#THREADS} requests are
 * released together, {@value Race#REPETITIONS} times on fresh data, with the shared SQL invariants
 * checked after each repetition. Only outcomes are asserted, never who won.
 */
@IntegrationTest
class CheckoutRaceTest {

    @Autowired
    Race race;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Test
    void k02_tabs_checking_out_the_same_hold_at_once_get_one_and_the_same_order() {
        race.repeat(repetition -> {
            BrowserSession customer = newCustomers(1).getFirst();
            JsonNode hold = acquire(customer, showSeatId("A1"), showSeatId("A2"));

            Outcomes<ApiResponse> outcomes = repetition.run(i -> checkout(customer, hold));

            assertThat(outcomes.failures()).isEmpty();
            assertThat(outcomes.successes()).extracting(ApiResponse::status).containsOnly(201, 200)
                    .containsOnlyOnce(201);
            assertThat(outcomes.successes()).extracting(response -> response.body().get("id").asLong())
                    .as("every tab sees the same Order").containsOnly(orderOf(hold));
            assertThat(orderedSeatCount()).isEqualTo(2);
        });
    }

    @Test
    void k02_checkout_racing_a_replacement_and_acquisitions_of_the_released_seat_moves_the_whole_reservation_or_none() {
        race.repeat(repetition -> {
            List<BrowserSession> contenders = newCustomers(Race.THREADS);
            long a1 = showSeatId("A1");
            long a2 = showSeatId("A2");
            long a3 = showSeatId("A3");
            BrowserSession owner = contenders.getFirst();
            JsonNode hold = acquire(owner, a1, a2);

            // Contender 0 checks out A1, A2; contender 1 replaces them with A2, A3 from the same
            // revision, releasing A1; the others are other Customers who want A1.
            Outcomes<ApiResponse> outcomes = repetition.run(i -> switch (i) {
                case 0 -> checkout(owner, hold);
                case 1 -> owner.post("/api/holds/" + hold.get("id").asLong() + "/replace",
                        Map.of("revision", hold.get("revision").asInt(), "showSeatIds", List.of(a2, a3)));
                default -> acquireResponse(contenders.get(i), a1);
            });

            assertThat(outcomes.failures()).isEmpty();
            ApiResponse checkout = outcomes.successes().get(0);
            ApiResponse replacement = outcomes.successes().get(1);
            List<ApiResponse> forA1 = IntStream.range(2, Race.THREADS).mapToObj(outcomes.successes()::get).toList();
            if (checkout.status() == 201) {
                assertThat(replacement.status()).isEqualTo(409);
                assertThat(replacement.body().get("reason").asString()).isEqualTo("HOLD_NOT_ACTIVE");
                assertThat(orderedSeats(checkout.body().get("id").asLong())).containsExactly(a1, a2);
                assertThat(forA1).extracting(ApiResponse::status).containsOnly(409);
            } else {
                assertThat(checkout.status()).isEqualTo(409);
                assertThat(checkout.body().get("reason").asString()).isEqualTo("STALE_HOLD");
                assertThat(replacement.status()).isEqualTo(200);
                assertThat(orderCount()).as("nothing was checked out").isZero();
                assertThat(forA1.stream().filter(response -> response.status() == 201)).hasSizeLessThanOrEqualTo(1);
            }
        });
    }

    // --- helpers -------------------------------------------------------------------------------

    private List<BrowserSession> newCustomers(int count) {
        return IntStream.range(0, count).mapToObj(i -> {
            String email = UUID.randomUUID() + "@example.test";
            customers.create(email);
            return customers.signIn(new TestCustomers.Credentials(email, TestCustomers.PASSWORD));
        }).toList();
    }

    private static ApiResponse checkout(BrowserSession customer, JsonNode hold) {
        return customer.post("/api/orders",
                Map.of("holdId", hold.get("id").asLong(), "revision", hold.get("revision").asInt()));
    }

    private static ApiResponse acquireResponse(BrowserSession customer, long... showSeatIds) {
        return customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", Arrays.stream(showSeatIds).boxed().toList()));
    }

    private static JsonNode acquire(BrowserSession customer, long... showSeatIds) {
        ApiResponse response = acquireResponse(customer, showSeatIds);
        assertThat(response.status()).isEqualTo(201);
        return response.body();
    }

    private long orderOf(JsonNode hold) {
        return jdbc.sql("select id from customer_order where hold_id = ?").param(hold.get("id").asLong())
                .query(Long.class).single();
    }

    private long orderCount() {
        return jdbc.sql("select count(*) from customer_order").query(Long.class).single();
    }

    private long orderedSeatCount() {
        return jdbc.sql("select count(*) from order_show_seat").query(Long.class).single();
    }

    private List<Long> orderedSeats(long order) {
        return jdbc.sql("select show_seat_id from order_show_seat where order_id = ? order by show_seat_id")
                .param(order).query(Long.class).list();
    }

    private long showSeatId(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss
                        join seat st on st.id = ss.seat_id
                        join show s on s.id = ss.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ? and st.label = ?""")
                .params(EVENT_1, VENUE_A, label).query(Long.class).single();
    }
}

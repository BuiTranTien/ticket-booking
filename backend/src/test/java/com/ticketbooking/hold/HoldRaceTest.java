package com.ticketbooking.hold;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.Race;
import com.ticketbooking.support.Race.Outcomes;
import com.ticketbooking.support.TestCustomers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Competing Holds (docs/verification-cases.md, C-01 to C-05): {@value Race#THREADS}
 * requests released together, {@value Race#REPETITIONS} times on fresh data, with the shared SQL
 * invariants checked after each repetition. Only outcomes are asserted, never who won.
 */
@IntegrationTest
class HoldRaceTest {

    @Autowired
    Race race;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Test
    void c01_ten_customers_race_for_one_show_seat_and_exactly_one_holds_it() {
        race.repeat(repetition -> {
            List<BrowserSession> contenders = newCustomers(Race.THREADS);
            long a1 = showSeatId("A1");

            Outcomes<ApiResponse> outcomes = repetition.run(i -> acquire(contenders.get(i), UUID.randomUUID(), a1));

            assertThat(outcomes.failures()).isEmpty();
            assertThat(statuses(outcomes)).containsOnly(201, 409).filteredOn(status -> status == 201).hasSize(1);
            outcomes.successes().stream().filter(response -> response.status() == 409).forEach(conflict -> {
                assertThat(conflict.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");
                assertThat(conflict.body().get("unavailableShowSeats").get(0).get("label").asString()).isEqualTo("A1");
            });
            assertThat(holdsOn(a1)).isEqualTo(1);
            assertThat(holdCount()).isEqualTo(1);
        });
    }

    @Test
    void c02_overlapping_selections_create_exactly_one_hold_and_the_losers_reserve_nothing() {
        race.repeat(repetition -> {
            List<BrowserSession> contenders = newCustomers(Race.THREADS);
            long[] firstThree = {showSeatId("A1"), showSeatId("A2"), showSeatId("A3")};
            long[] lastThree = {showSeatId("A3"), showSeatId("A4"), showSeatId("A5")};

            Outcomes<ApiResponse> outcomes = repetition.run(i ->
                    acquire(contenders.get(i), UUID.randomUUID(), i % 2 == 0 ? firstThree : lastThree));

            assertThat(outcomes.failures()).isEmpty();
            assertThat(statuses(outcomes)).containsOnly(201, 409).filteredOn(status -> status == 201).hasSize(1);
            assertThat(holdCount()).isEqualTo(1);
            assertThat(heldSeatCount()).as("only the winner's three seats are held").isEqualTo(3);
        });
    }

    @Test
    void c03_the_same_seats_requested_in_opposite_order_never_deadlock() {
        race.repeat(repetition -> {
            List<BrowserSession> contenders = newCustomers(Race.THREADS);
            long a1 = showSeatId("A1");
            long a2 = showSeatId("A2");

            Outcomes<ApiResponse> outcomes = repetition.run(i ->
                    acquire(contenders.get(i), UUID.randomUUID(), i % 2 == 0 ? new long[] {a1, a2} : new long[] {a2, a1}));

            // PostgreSQL would abort a deadlocked transaction, which the API would answer with a 500.
            assertThat(outcomes.failures()).isEmpty();
            assertThat(statuses(outcomes)).containsOnly(201, 409).filteredOn(status -> status == 201).hasSize(1);
            assertThat(holdCount()).isEqualTo(1);
            assertThat(heldSeatCount()).isEqualTo(2);
        });
    }

    @Test
    void c04_a_replacement_racing_acquisitions_of_the_seats_it_releases_and_takes_leaves_one_owner_per_seat() {
        race.repeat(repetition -> {
            List<BrowserSession> contenders = newCustomers(Race.THREADS);
            long a1 = showSeatId("A1");
            long a2 = showSeatId("A2");
            long a3 = showSeatId("A3");
            BrowserSession replacer = contenders.getFirst();
            JsonNode hold = acquire(replacer, UUID.randomUUID(), a1, a2).body();

            // Contender 0 replaces A1, A2 with A2, A3; odd contenders want the released A1, even ones A3.
            Outcomes<ApiResponse> outcomes = repetition.run(i -> i == 0
                    ? replacer.post("/api/holds/" + hold.get("id").asLong() + "/replace",
                            Map.of("revision", hold.get("revision").asInt(), "showSeatIds", List.of(a2, a3)))
                    : acquire(contenders.get(i), UUID.randomUUID(), i % 2 == 1 ? a1 : a3));

            assertThat(outcomes.failures()).isEmpty();
            ApiResponse replacement = outcomes.successes().getFirst();
            List<ApiResponse> forA1 = IntStream.range(1, Race.THREADS).filter(i -> i % 2 == 1)
                    .mapToObj(outcomes.successes()::get).toList();
            List<ApiResponse> forA3 = IntStream.range(1, Race.THREADS).filter(i -> i % 2 == 0)
                    .mapToObj(outcomes.successes()::get).toList();
            if (replacement.status() == 200) {
                assertThat(heldShowSeats(hold)).containsExactly(a2, a3);
                assertThat(forA1.stream().filter(response -> response.status() == 201)).hasSizeLessThanOrEqualTo(1);
                assertThat(forA3).extracting(ApiResponse::status).containsOnly(409);
            } else {
                assertThat(replacement.status()).isEqualTo(409);
                assertThat(replacement.body().get("reason").asString()).isEqualTo("SEATS_UNAVAILABLE");
                assertThat(heldShowSeats(hold)).as("all or nothing").containsExactly(a1, a2);
                assertThat(forA1).extracting(ApiResponse::status).containsOnly(409);
                assertThat(forA3).extracting(ApiResponse::status).containsOnlyOnce(201);
            }
            assertThat(holdsOn(a1)).isLessThanOrEqualTo(1);
            assertThat(holdsOn(a2)).isEqualTo(1);
            assertThat(holdsOn(a3)).isLessThanOrEqualTo(1);
        });
    }

    @Test
    void c05_retries_of_one_acquisition_return_the_same_hold_and_deadline() {
        race.repeat(repetition -> {
            BrowserSession customer = newCustomers(1).getFirst();
            UUID request = UUID.randomUUID();
            long a1 = showSeatId("A1");
            long a2 = showSeatId("A2");

            Outcomes<ApiResponse> outcomes = repetition.run(i -> acquire(customer, request, a1, a2));

            assertThat(outcomes.failures()).isEmpty();
            assertThat(statuses(outcomes)).containsOnly(200, 201).filteredOn(status -> status == 201).hasSize(1);
            assertThat(outcomes.successes().stream().map(response -> response.body().get("id").asLong()).distinct())
                    .hasSize(1);
            assertThat(outcomes.successes().stream().map(response -> response.body().get("deadline").asString())
                    .distinct()).hasSize(1);
            assertThat(holdCount()).isEqualTo(1);
        });
    }

    @Test
    void one_customer_racing_different_acquisitions_ends_up_with_one_hold() {
        race.repeat(repetition -> {
            BrowserSession customer = newCustomers(1).getFirst();
            List<String> labels = List.of("A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8", "B1", "B2");
            List<Long> seats = labels.stream().map(this::showSeatId).toList();

            Outcomes<ApiResponse> outcomes = repetition.run(i -> acquire(customer, UUID.randomUUID(), seats.get(i)));

            assertThat(outcomes.failures()).isEmpty();
            assertThat(statuses(outcomes)).containsOnly(201, 409).filteredOn(status -> status == 201).hasSize(1);
            outcomes.successes().stream().filter(response -> response.status() == 409).forEach(conflict ->
                    assertThat(conflict.body().get("reason").asString()).isEqualTo("HOLD_EXISTS"));
            assertThat(holdCount()).isEqualTo(1);
        });
    }

    /** Signs in {@code count} new Customers in parallel: sign-in checks a BCrypt hash, which is slow on purpose. */
    private List<BrowserSession> newCustomers(int count) {
        return IntStream.range(0, count).parallel()
                .mapToObj(i -> {
                    String email = UUID.randomUUID() + "@example.test";
                    customers.create(email);
                    return customers.signIn(new TestCustomers.Credentials(email, TestCustomers.PASSWORD));
                })
                .toList();
    }

    private static ApiResponse acquire(BrowserSession customer, UUID requestId, long... showSeatIds) {
        return customer.post("/api/holds", Map.of("requestId", requestId.toString(), "showSeatIds", showSeatIds));
    }

    private static List<Integer> statuses(Outcomes<ApiResponse> outcomes) {
        return outcomes.successes().stream().map(ApiResponse::status).toList();
    }

    /** A ShowSeat of Event 1 at Venue A, where every race takes place. */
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

    private List<Long> heldShowSeats(JsonNode hold) {
        return jdbc.sql("select show_seat_id from hold_show_seat where hold_id = ? order by show_seat_id")
                .param(hold.get("id").asLong()).query(Long.class).list();
    }

    private long holdCount() {
        return jdbc.sql("select count(*) from hold").query(Long.class).single();
    }

    private long heldSeatCount() {
        return jdbc.sql("select count(*) from hold_show_seat").query(Long.class).single();
    }

    private long holdsOn(long showSeat) {
        return jdbc.sql("select count(*) from hold_show_seat where show_seat_id = ?").param(showSeat)
                .query(Long.class).single();
    }
}

package com.ticketbooking.payment;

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
 * Payment under concurrency (case R-07, ADR 0005): a cancellation and a success confirmation of
 * the same Order are serialised by its row lock, so exactly one wins. {@value Race#THREADS} requests are released together,
 * {@value Race#REPETITIONS} times on fresh data, with the shared SQL invariants checked after each
 * repetition. Only outcomes are asserted, never who won.
 */
@IntegrationTest
class PaymentRaceTest {

    @Autowired
    Race race;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Test
    void r07_a_cancellation_racing_a_success_confirmation_has_exactly_one_winner() {
        race.repeat(repetition -> {
            BrowserSession customer = newCustomer();
            long order = order(customer, "A1", "A2");
            long attempt = customer.post("/api/orders/" + order + "/payment-attempts", null).body().get("id").asLong();

            // Even contenders cancel the Order, odd ones confirm its open attempt with success.
            Outcomes<ApiResponse> outcomes = repetition.run(i -> i % 2 == 0
                    ? customer.post("/api/orders/" + order + "/cancel", null)
                    : customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", "SUCCESS")));

            assertThat(outcomes.failures()).isEmpty();
            List<ApiResponse> cancellations = byParity(outcomes.successes(), 0);
            List<ApiResponse> confirmations = byParity(outcomes.successes(), 1);
            String storedOrder = jdbc.sql("select status from customer_order where id = ?").param(order)
                    .query(String.class).single();
            String attemptStatus = jdbc.sql("select status from payment_attempt where id = ?").param(attempt)
                    .query(String.class).single();
            long tickets = jdbc.sql("select count(*) from ticket where order_id = ?").param(order)
                    .query(Long.class).single();
            long sold = jdbc.sql("""
                            select count(*) from show_seat ss join order_show_seat os on os.show_seat_id = ss.id
                            where os.order_id = ? and ss.status = 'SOLD'""")
                    .param(order).query(Long.class).single();
            assertThat(storedOrder).isIn("PAID", "CANCELLED");
            if (storedOrder.equals("PAID")) {
                assertThat(attemptStatus).isEqualTo("SUCCEEDED");
                assertThat(tickets).isEqualTo(2);
                assertThat(sold).isEqualTo(2);
                assertThat(confirmations).allSatisfy(response -> {
                    assertThat(response.status()).isEqualTo(200);
                    assertThat(response.body().get("status").asString()).isEqualTo("SUCCEEDED");
                });
                assertThat(cancellations).allSatisfy(response -> {
                    assertThat(response.status()).isEqualTo(409);
                    assertThat(response.body().get("reason").asString()).isEqualTo("ORDER_PAID");
                    assertThat(response.body().get("order").get("status").asString()).isEqualTo("PAID");
                });
            } else {
                assertThat(attemptStatus).isEqualTo("REJECTED");
                assertThat(tickets).as("never both Cancelled and ticketed").isZero();
                assertThat(sold).isZero();
                assertThat(cancellations).allSatisfy(response -> {
                    assertThat(response.status()).isEqualTo(200);
                    assertThat(response.body().get("status").asString()).isEqualTo("CANCELLED");
                });
                assertThat(confirmations).allSatisfy(response -> {
                    assertThat(response.status()).isEqualTo(409);
                    assertThat(response.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
                    assertThat(response.body().get("order").get("status").asString()).isEqualTo("CANCELLED");
                    assertThat(response.body().get("attempt").get("status").asString()).isEqualTo("REJECTED");
                });
            }
        });
    }

    // --- helpers -------------------------------------------------------------------------------

    /** The responses of the contenders whose index is even ({@code parity} 0) or odd (1). */
    private static List<ApiResponse> byParity(List<ApiResponse> responses, int parity) {
        return IntStream.range(0, responses.size()).filter(i -> i % 2 == parity).mapToObj(responses::get).toList();
    }

    private BrowserSession newCustomer() {
        String email = UUID.randomUUID() + "@example.test";
        customers.create(email);
        return customers.signIn(new TestCustomers.Credentials(email, TestCustomers.PASSWORD));
    }

    /** Holds these seats of Event 1 at Venue A, checks them out and returns the Pending Order's id. */
    private long order(BrowserSession customer, String... labels) {
        JsonNode hold = customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(),
                "showSeatIds", List.of(labels).stream().map(this::showSeatId).toList())).body();
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.get("id").asLong(), "revision", hold.get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        return order.body().get("id").asLong();
    }

    private long showSeatId(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss
                        join seat st on st.id = ss.seat_id
                        join show s on s.id = ss.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where e.name = 'Event 1' and v.name = 'Venue A' and st.label = ?""")
                .param(label).query(Long.class).single();
    }
}

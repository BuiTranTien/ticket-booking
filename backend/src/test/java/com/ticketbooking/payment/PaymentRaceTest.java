package com.ticketbooking.payment;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.confirmation.OrderConfirmationSender;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.Mailbox;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.Race;
import com.ticketbooking.support.Race.Outcomes;
import com.ticketbooking.support.Responses;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Payment under concurrency (ADR 0005). A confirmation reads the Clock only once it holds the
 * Order's row lock and its ShowSeat locks, so it is serialised with repeats of itself (case R-02),
 * with a cancellation (case R-07) and with whatever happens at the deadline (case E-05): the first
 * to lock wins.
 * {@value Race#THREADS} requests are released together, {@value Race#REPETITIONS} times on fresh
 * data, with the shared SQL invariants checked after each repetition. Only outcomes are asserted,
 * never who won.
 */
@IntegrationTest
class PaymentRaceTest {

    @Autowired
    Race race;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    Mailbox mailbox;

    @Autowired
    OrderConfirmationSender sender;

    /** Every Hold acquired at the default instant of the test Clock ends five minutes later. */
    private static final Instant DEADLINE = MutableClock.DEFAULT_INSTANT.plus(Duration.ofMinutes(5));

    @Test
    void r02_ten_confirmations_of_the_same_attempt_at_once_issue_one_ticket_per_show_seat_and_one_order_confirmation() {
        race.repeat(repetition -> {
            BrowserSession customer = newCustomer();
            long order = order(customer, "A1", "A2", "C3");
            long attempt = customer.post("/api/orders/" + order + "/payment-attempts", null).body().get("id").asLong();

            Outcomes<ApiResponse> outcomes = repetition.run(i ->
                    customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", "SUCCESS")));

            assertThat(outcomes.failures()).isEmpty();
            ApiResponse first = outcomes.successes().getFirst();
            assertThat(first.status()).as("no confirmation trips the unique constraint").isEqualTo(200);
            assertThat(first.body().get("status").asString()).isEqualTo("SUCCEEDED");
            assertThat(first.body().get("tickets").size()).isEqualTo(3);
            for (ApiResponse confirmation : outcomes.successes()) {
                Responses.assertIndistinguishable(confirmation, first, "every confirmation");
            }
            assertThat(jdbc.sql("select status from payment_attempt where order_id = ?").param(order)
                    .query(String.class).list()).containsExactly("SUCCEEDED");
            assertThat(jdbc.sql("select show_seat_id from ticket where order_id = ? order by show_seat_id").param(order)
                    .query(Long.class).list())
                    .as("exactly one Ticket per ShowSeat")
                    .containsExactlyElementsOf(List.of("A1", "A2", "C3").stream().map(this::showSeatId).sorted().toList());
            assertThat(jdbc.sql("select status from customer_order where id = ?").param(order)
                    .query(String.class).single()).isEqualTo("PAID");
            assertThat(jdbc.sql("select count(*) from order_confirmation_outbox where order_id = ?").param(order)
                    .query(Long.class).single()).as("exactly one Order Confirmation queued").isEqualTo(1);
            sender.sendDue();
            assertThat(mailbox.messages()).as("exactly one Order Confirmation sent").hasSize(1);
        });
    }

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

    @Test
    void e05_a_confirmation_racing_the_moment_of_expiry_ends_paid_with_its_tickets_or_expired_with_none() {
        race.repeat(repetition -> {
            BrowserSession customer = newCustomer();
            List<BrowserSession> others = IntStream.range(0, 5).mapToObj(i -> newCustomer()).toList();
            long order = order(customer, "A1", "A2");
            long attempt = customer.post("/api/orders/" + order + "/payment-attempts", null).body().get("id").asLong();
            List<Long> seats = List.of(showSeatId("A1"), showSeatId("A2"));
            clock.set(DEADLINE.minusMillis(1));

            // Contender 0 is the deadline arriving; 1 to 4 confirm success; 5 to 9 are other
            // Customers who want the same seats the moment they are free. Moving the Clock is far
            // quicker than a request, so contender 0 first makes 0 to 3 requests of its own,
            // varying by repetition, so the deadline lands before, among and after the confirmations.
            // How the repetitions split between Paid and Expired depends on the machine; neither
            // branch is required, and both assert only outcomes and the SQL invariants.
            Outcomes<ApiResponse> outcomes = repetition.run(i -> {
                if (i == 0) {
                    for (int request = 0; request < repetition.number() % 4; request++) {
                        customer.get("/api/orders/" + order);
                    }
                    clock.set(DEADLINE);
                    return null;
                }
                return i < 5
                        ? customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", "SUCCESS"))
                        : others.get(i - 5).post("/api/holds",
                                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", seats));
            });

            assertThat(outcomes.failures()).isEmpty();
            List<ApiResponse> confirmations = outcomes.successes().subList(1, 5);
            List<ApiResponse> acquisitions = outcomes.successes().subList(5, Race.THREADS);
            String attemptStatus = jdbc.sql("select status from payment_attempt where id = ?").param(attempt)
                    .query(String.class).single();
            long tickets = jdbc.sql("select count(*) from ticket where order_id = ?").param(order)
                    .query(Long.class).single();
            long sold = jdbc.sql("select count(*) from show_seat where id = any(?) and status = 'SOLD'")
                    .param(seats.toArray(Long[]::new)).query(Long.class).single();
            String orderStatus = customer.get("/api/orders/" + order).body().get("status").asString();
            assertThat(orderStatus).isIn("PAID", "EXPIRED");
            if (orderStatus.equals("PAID")) {
                assertThat(attemptStatus).isEqualTo("SUCCEEDED");
                assertThat(tickets).isEqualTo(2);
                assertThat(sold).isEqualTo(2);
                assertThat(confirmations).allSatisfy(response -> {
                    assertThat(response.status()).isEqualTo(200);
                    assertThat(response.body().get("status").asString()).isEqualTo("SUCCEEDED");
                });
                assertThat(acquisitions).extracting(ApiResponse::status).as("the seats are Sold").containsOnly(409);
            } else {
                assertThat(attemptStatus).isEqualTo("REJECTED");
                assertThat(tickets).as("never a mixture").isZero();
                assertThat(sold).isZero();
                assertThat(confirmations).allSatisfy(response -> {
                    assertThat(response.status()).isEqualTo(409);
                    assertThat(response.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
                    assertThat(response.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
                    assertThat(response.body().get("attempt").get("status").asString()).isEqualTo("REJECTED");
                });
                assertThat(acquisitions.stream().filter(response -> response.status() == 201))
                        .as("at most one other Customer gets the released seats").hasSizeLessThanOrEqualTo(1);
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
                        where e.name = ? and v.name = ? and st.label = ?""")
                .params(EVENT_1, VENUE_A, label).query(Long.class).single();
    }
}

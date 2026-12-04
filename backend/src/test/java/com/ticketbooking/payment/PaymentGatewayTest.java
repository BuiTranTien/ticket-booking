package com.ticketbooking.payment;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.TestCustomers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The Payment Gateway is picked once, at startup (ADR 0010). With no gateway configured, as in
 * every test, Payment Attempts are paid through the mock gateway, and each attempt names its
 * gateway so the browser knows how it is paid.
 */
@IntegrationTest
class PaymentGatewayTest {

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
    }

    @Test
    void y01_with_no_gateway_configured_attempts_are_paid_through_the_mock_gateway() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = Bookings.checkout(customer, Bookings.hold(customer, showSeatIds("A1")));

        ApiResponse started = customer.post("/api/orders/" + order + "/payment-attempts", null);

        assertThat(started.status()).isEqualTo(201);
        assertThat(started.body().get("gateway").asString()).isEqualTo("MOCK");
        long attempt = started.body().get("id").asLong();
        assertThat(customer.get("/api/payment-attempts/" + attempt).body().get("gateway").asString())
                .isEqualTo("MOCK");

        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt + "/confirm",
                Map.of("outcome", "SUCCESS"));

        assertThat(paid.status()).as("the mock gateway takes its outcome from the browser").isEqualTo(200);
        assertThat(paid.body().get("gateway").asString()).isEqualTo("MOCK");
        assertThat(paid.body().get("order").get("status").asString()).isEqualTo("PAID");
    }

    private List<Long> showSeatIds(String... labels) {
        return List.of(labels).stream()
                .map(label -> jdbc.sql("""
                                select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                                join show s on s.id = ss.show_id join event e on e.id = s.event_id
                                join venue v on v.id = s.venue_id
                                where e.name = ? and v.name = ? and st.label = ?""")
                        .params(EVENT_1, VENUE_A, label).query(Long.class).single())
                .toList();
    }
}

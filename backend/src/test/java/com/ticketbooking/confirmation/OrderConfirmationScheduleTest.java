package com.ticketbooking.confirmation;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.Mailbox;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The background sender runs on its own schedule (ADR 0008): paying an Order is all it takes for
 * the Order Confirmation to arrive. Every other test disables the schedule and runs the sender
 * itself, so this class gets an application context of its own. While the schema is reset before
 * the class, the schedule logs a few errors for the missing outbox table; they are expected.
 */
@IntegrationTest
class OrderConfirmationScheduleTest {

    @DynamicPropertySource
    static void schedule(DynamicPropertyRegistry registry) {
        registry.add("ticket-booking.order-confirmation.schedule.enabled", () -> "true");
        registry.add("ticket-booking.order-confirmation.schedule.poll-interval", () -> "PT0.2S");
    }

    @Autowired
    TestCustomers customers;

    @Autowired
    Mailbox mailbox;

    @Autowired
    JdbcClient jdbc;

    @Test
    void a_paid_order_s_confirmation_is_sent_in_the_background() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long show = jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(EVENT_1, VENUE_A).query(Long.class).single();
        long seat = jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.label = 'A1'""")
                .param(show).query(Long.class).single();
        ApiResponse hold = customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", List.of(seat)));
        long order = customer.post("/api/orders",
                Map.of("holdId", hold.body().get("id").asLong(), "revision", hold.body().get("revision").asInt()))
                .body().get("id").asLong();
        long attempt = customer.post("/api/orders/" + order + "/payment-attempts", null).body().get("id").asLong();

        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", "SUCCESS"));

        assertThat(paid.status()).isEqualTo(200);
        assertThat(mailbox.awaitMessages(1, Duration.ofSeconds(15))).singleElement()
                .satisfies(message -> assertThat(message.text()).contains("Order " + order));
        assertThat(jdbc.sql("select status from order_confirmation_outbox where order_id = ?").param(order)
                .query(String.class).single()).isEqualTo("SENT");
    }
}

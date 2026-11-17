package com.ticketbooking.identity;

import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.shared.web.NotFound;
import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.OwnershipIsolation;
import com.ticketbooking.support.TestCustomers;
import java.sql.Timestamp;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cases A-01 and A-02: anonymous visitors browse but cannot use booking actions, and a signed-in
 * Customer cannot tell another Customer's resource from a nonexistent one (ADR 0002).
 *
 * <p>No booking action exists yet, so A-02 is shown with {@link OwnedHolds}, a test-only endpoint
 * that reads and cancels a Hold the way booking actions must: Customer from the session, lookup by
 * id and Customer together, {@link NotFound} otherwise.
 */
@IntegrationTest
@Import(CustomerAccessTest.OwnedHolds.class)
class CustomerAccessTest {

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Test
    void anonymous_visitors_browse_events_shows_and_seat_maps() {
        long show = jdbc.sql("select min(id) from show").query(Long.class).single();

        assertThat(api.get("/api/events").status()).isEqualTo(200);
        assertThat(api.get("/api/shows/" + show).status()).isEqualTo(200);
        assertThat(api.get("/api/shows/" + (show + 1000)).status()).as("an unknown Show is still public").isEqualTo(404);
        assertThat(api.get("/api/system/status").status()).isEqualTo(200);
        assertThat(api.get("/api/docs").status()).isEqualTo(200);
    }

    @Test
    void anonymous_requests_to_booking_actions_are_rejected() {
        long hold = insertHold(customers.create());

        // Booking actions, existing or still to come, are private unless deliberately opened.
        assertThat(api.get("/api/test/holds/" + hold).status()).isEqualTo(401);
        assertThat(api.post("/api/test/holds/" + hold + "/cancel", null).status()).isEqualTo(401);
        assertThat(api.post("/api/holds", Map.of("showSeatIds", new long[] {1, 2})).status()).isEqualTo(401);
        assertThat(api.get("/api/orders/1").status()).isEqualTo(401);
        assertThat(api.post("/api/orders/1/payment-attempts", null).status()).isEqualTo(401);
        assertThat(api.get("/api/tickets").status()).isEqualTo(401);
        assertThat(api.get("/api/me").status()).isEqualTo(401);

        assertThat(holdStatus(hold)).as("the rejected cancellation changed nothing").isEqualTo("ACTIVE");
    }

    @Test
    void the_customer_comes_from_the_session_never_from_the_request() {
        BrowserSession first = customers.signIn(CUSTOMER_1);
        long secondId = customerId(CUSTOMER_2.email());

        ApiResponse me = first.send("GET", "/api/me?customerId=" + secondId, null);

        assertThat(me.body().get("email").asString()).isEqualTo(CUSTOMER_1.email());
    }

    @Test
    void another_customers_hold_and_a_nonexistent_hold_return_the_identical_not_found() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long hold = insertHold(customerId(CUSTOMER_1.email()));
        long nonexistent = jdbc.sql("select max(id) + 1000 from hold").query(Long.class).single();

        ApiResponse read = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/test/holds/" + id), owner, other, hold, nonexistent);
        assertThat(read.body().get("status").asString()).isEqualTo("ACTIVE");

        ApiResponse cancel = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.post("/api/test/holds/" + id + "/cancel", null), owner, other, hold, nonexistent);
        assertThat(cancel.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(holdStatus(hold)).isEqualTo("CANCELLED");
    }

    @Test
    void the_not_found_body_reveals_nothing_about_the_request() {
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long hold = insertHold(customerId(CUSTOMER_1.email()));

        ApiResponse response = other.get("/api/test/holds/" + hold);

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.body().propertyNames()).containsExactlyInAnyOrder("status", "error", "message");
        assertThat(response.body().toString()).doesNotContain(Long.toString(hold), "customer", "hold");
        assertThat(holdStatus(hold)).isEqualTo("ACTIVE");
    }

    private long insertHold(long customer) {
        return jdbc.sql("""
                        insert into hold (customer_id, show_id, status, deadline, created_at)
                        values (?, (select min(id) from show), 'ACTIVE', ?, ?) returning id""")
                .params(customer, Timestamp.from(clock.instant().plusSeconds(300)), Timestamp.from(clock.instant()))
                .query(Long.class).single();
    }

    private String holdStatus(long hold) {
        return jdbc.sql("select status from hold where id = ?").param(hold).query(String.class).single();
    }

    private long customerId(String email) {
        return jdbc.sql("select id from customer where email = ?").param(email).query(Long.class).single();
    }

    /** A stand-in booking action following the ownership convention every real one must follow. */
    @TestConfiguration(proxyBeanMethods = false)
    @RestController
    static class OwnedHolds {

        private final JdbcClient jdbc;

        OwnedHolds(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @GetMapping("/api/test/holds/{holdId}")
        HoldView hold(@PathVariable long holdId, @AuthenticationPrincipal SignedInCustomer customer) {
            return jdbc.sql("select id, status from hold where id = ? and customer_id = ?")
                    .params(holdId, customer.id())
                    .query((rs, row) -> new HoldView(rs.getLong("id"), rs.getString("status")))
                    .optional()
                    .orElseThrow(NotFound::new);
        }

        @PostMapping("/api/test/holds/{holdId}/cancel")
        HoldView cancel(@PathVariable long holdId, @AuthenticationPrincipal SignedInCustomer customer) {
            int cancelled = jdbc.sql("update hold set status = 'CANCELLED' where id = ? and customer_id = ?")
                    .params(holdId, customer.id())
                    .update();
            if (cancelled == 0) {
                throw new NotFound();
            }
            return hold(holdId, customer);
        }

        record HoldView(long id, String status) {
        }
    }
}

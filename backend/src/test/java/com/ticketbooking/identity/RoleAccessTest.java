package com.ticketbooking.identity;

import static com.ticketbooking.support.SeedAccounts.ADMIN;
import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.TestCustomers;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Roles take effect (ADR 0006): only Customers book, and only Organizers reach the Organizer endpoints. */
@IntegrationTest
class RoleAccessTest {

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Test
    void the_seeded_organizers_and_admin_sign_in_with_their_roles() {
        assertThat(customers.signIn(ORGANIZER_1).get("/api/me").body().get("role").asString()).isEqualTo("ORGANIZER");
        assertThat(customers.signIn(ADMIN).get("/api/me").body().get("role").asString()).isEqualTo("ADMIN");
    }

    @Test
    void organizers_and_admins_cannot_book() {
        long seat = jdbc.sql("select min(id) from show_seat").query(Long.class).single();
        for (BrowserSession notCustomer : new BrowserSession[] {customers.signIn(ORGANIZER_1), customers.signIn(ADMIN)}) {
            assertThat(notCustomer.post("/api/holds", Map.of("requestId", UUID.randomUUID(), "showSeatIds",
                    new long[] {seat})).status()).isEqualTo(403);
            assertThat(notCustomer.get("/api/holds/current").status()).isEqualTo(403);
            assertThat(notCustomer.get("/api/orders").status()).isEqualTo(403);
            assertThat(notCustomer.post("/api/orders", Map.of("holdId", 1, "revision", 1)).status()).isEqualTo(403);
            assertThat(notCustomer.post("/api/orders/1/payment-attempts", null).status()).isEqualTo(403);
            assertThat(notCustomer.get("/api/payment-attempts/1").status()).isEqualTo(403);
            assertThat(notCustomer.get("/api/tickets").status()).isEqualTo(403);
            assertThat(notCustomer.get("/api/me").status()).as("every Account sees itself").isEqualTo(200);
        }
        assertThat(jdbc.sql("select count(*) from hold").query(Long.class).single()).isZero();
    }

    @Test
    void customers_and_admins_cannot_use_organizer_endpoints() {
        for (BrowserSession notOrganizer : new BrowserSession[] {customers.signIn(CUSTOMER_1), customers.signIn(ADMIN)}) {
            assertThat(notOrganizer.get("/api/organizer/events").status()).isEqualTo(403);
            assertThat(notOrganizer.post("/api/organizer/events", Map.of("name", "Mine now")).status()).isEqualTo(403);
        }
        assertThat(api.get("/api/organizer/events").status()).as("anonymous").isEqualTo(401);
        assertThat(customers.signIn(ORGANIZER_1).get("/api/organizer/events").status()).isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from event where name = 'Mine now'").query(Long.class).single()).isZero();
    }
}

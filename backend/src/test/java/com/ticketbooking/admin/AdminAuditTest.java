package com.ticketbooking.admin;

import static com.ticketbooking.support.SeedAccounts.ADMIN;
import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedAccounts.ORGANIZER_2;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import com.ticketbooking.support.TestCustomers.Credentials;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Admin changes write Audit Entries in the same transaction (ADR 0006): creating an Organizer,
 * locking and unlocking. Admins list every Audit Entry, Organizers' too, newest first, filtered by
 * actor and action.
 */
@IntegrationTest
class AdminAuditTest {

    @Autowired
    TestCustomers accounts;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    BrowserSession admin;

    @BeforeEach
    void signInAsAdmin() {
        freshDatabase.reset();
        admin = accounts.signIn(ADMIN);
    }

    @Test
    void creating_an_organizer_locking_and_unlocking_each_write_one_audit_entry() {
        long adminId = id(ADMIN);
        long organizer = admin.post("/api/admin/organizers", Map.of("email", "organizer3@example.com",
                "fullName", "Organizer 3", "temporaryPassword", "temporary-password")).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(1));
        admin.post("/api/admin/accounts/" + id(CUSTOMER_1) + "/lock", null);
        clock.advance(Duration.ofMinutes(1));
        admin.post("/api/admin/accounts/" + id(CUSTOMER_1) + "/unlock", null);

        List<JsonNode> entries = admin.get("/api/admin/audit-entries").body().get("items").valueStream().toList();

        assertThat(entries).extracting(AdminAuditTest::describe).containsExactly(
                adminId + " ACCOUNT_UNLOCKED ACCOUNT " + id(CUSTOMER_1) + " | Unlocked Customer customer1@example.com",
                adminId + " ACCOUNT_LOCKED ACCOUNT " + id(CUSTOMER_1) + " | Locked Customer customer1@example.com",
                adminId + " ORGANIZER_CREATED ACCOUNT " + organizer
                        + " | Created Organizer \"Organizer 3\" <organizer3@example.com>");
        assertThat(Instant.parse(entries.get(0).get("createdAt").asString())).isEqualTo(clock.instant());
        assertThat(entries.get(0).get("actor").get("email").asString()).isEqualTo(ADMIN.email());
        assertThat(entries.get(0).get("actor").get("role").asString()).isEqualTo("ADMIN");
    }

    @Test
    void a_refused_or_repeated_admin_change_writes_no_audit_entry() {
        admin.post("/api/admin/accounts/" + id(CUSTOMER_1) + "/lock", null);

        assertThat(admin.post("/api/admin/accounts/" + id(CUSTOMER_1) + "/lock", null).status()).isEqualTo(200);
        assertThat(admin.post("/api/admin/accounts/" + id(ORGANIZER_1) + "/unlock", null).status()).isEqualTo(200);
        assertThat(admin.post("/api/admin/accounts/" + id(ADMIN) + "/lock", null).status()).isEqualTo(409);
        assertThat(admin.post("/api/admin/organizers", Map.of("email", CUSTOMER_1.email(), "fullName", "Taken",
                "temporaryPassword", "temporary-password")).status()).isEqualTo(409);

        assertThat(jdbc.sql("select action from audit_entry").query(String.class).list())
                .containsExactly("ACCOUNT_LOCKED");
    }

    @Test
    void the_audit_list_is_newest_first_and_filters_by_actor_and_action() {
        BrowserSession first = accounts.signIn(ORGANIZER_1);
        BrowserSession second = accounts.signIn(ORGANIZER_2);
        long firstEvent = first.post("/api/organizer/events", Map.of("name", "First")).body().get("id").asLong();
        long secondEvent = second.post("/api/organizer/events", Map.of("name", "Second")).body().get("id").asLong();
        admin.post("/api/admin/accounts/" + id(CUSTOMER_1) + "/lock", null);
        admin.post("/api/admin/accounts/" + id(ORGANIZER_2) + "/lock", null);

        assertThat(actions(admin.get("/api/admin/audit-entries")))
                .containsExactly("ACCOUNT_LOCKED", "ACCOUNT_LOCKED", "EVENT_CREATED " + secondEvent,
                        "EVENT_CREATED " + firstEvent);
        assertThat(actions(admin.get("/api/admin/audit-entries?actorId=" + id(ORGANIZER_1))))
                .containsExactly("EVENT_CREATED " + firstEvent);
        assertThat(actions(admin.get("/api/admin/audit-entries?action=EVENT_CREATED")))
                .containsExactly("EVENT_CREATED " + secondEvent, "EVENT_CREATED " + firstEvent);
        assertThat(actions(admin.get("/api/admin/audit-entries?actorId=" + id(ADMIN) + "&action=EVENT_CREATED")))
                .isEmpty();
        assertThat(admin.get("/api/admin/audit-entries?action=NOT_AN_ACTION").status()).isEqualTo(400);
    }

    @Test
    void the_audit_list_comes_in_pages() {
        BrowserSession organizer = accounts.signIn(ORGANIZER_1);
        for (int i = 1; i <= 3; i++) {
            organizer.post("/api/organizer/events", Map.of("name", "Event " + i));
        }

        JsonNode page = admin.get("/api/admin/audit-entries?page=1&size=2").body();

        assertThat(page.get("page").asInt()).isEqualTo(1);
        assertThat(page.get("size").asInt()).isEqualTo(2);
        assertThat(page.get("totalItems").asLong()).isEqualTo(3);
        assertThat(page.get("totalPages").asLong()).isEqualTo(2);
        assertThat(page.get("items").valueStream().map(e -> e.get("summary").asString()))
                .containsExactly("Created Draft \"Event 1\"");
    }

    private static String describe(JsonNode entry) {
        return entry.get("actor").get("id").asLong() + " " + entry.get("action").asString() + " "
                + entry.get("targetType").asString() + " " + entry.get("targetId").asLong() + " | "
                + entry.get("summary").asString();
    }

    /** Each entry's action, with the target id for Event changes. */
    private static List<String> actions(ApiResponse list) {
        assertThat(list.status()).isEqualTo(200);
        return list.body().get("items").valueStream()
                .map(e -> e.get("targetType").asString().equals("EVENT")
                        ? e.get("action").asString() + " " + e.get("targetId").asLong()
                        : e.get("action").asString())
                .toList();
    }

    private long id(Credentials account) {
        return jdbc.sql("select id from account where email = ?").param(account.email()).query(Long.class).single();
    }
}

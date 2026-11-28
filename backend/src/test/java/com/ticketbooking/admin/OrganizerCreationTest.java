package com.ticketbooking.admin;

import static com.ticketbooking.support.Responses.fieldsWithErrors;
import static com.ticketbooking.support.SeedAccounts.ADMIN;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.TestCustomers;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * An Admin creates Organizers with an email, a full name and a temporary password (ADR 0006); the
 * Organizer signs in with it and changes it. Roles never change, so this is the only way to an Organizer.
 */
@IntegrationTest
class OrganizerCreationTest {

    private static final String TEMPORARY_PASSWORD = "temporary-password";

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers accounts;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    JdbcClient jdbc;

    BrowserSession admin;

    @BeforeEach
    void signInAsAdmin() {
        freshDatabase.reset();
        admin = accounts.signIn(ADMIN);
    }

    @Test
    void a_created_organizer_signs_in_with_the_temporary_password_and_changes_it() {
        ApiResponse created = createOrganizer(" Organizer3@Example.com ", " Organizer 3 ", TEMPORARY_PASSWORD);

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().get("email").asString()).isEqualTo("organizer3@example.com");
        assertThat(created.body().get("fullName").asString()).isEqualTo("Organizer 3");
        assertThat(created.body().get("role").asString()).isEqualTo("ORGANIZER");
        assertThat(created.body().get("locked").asBoolean()).isFalse();

        BrowserSession organizer = api.signIn("organizer3@example.com", TEMPORARY_PASSWORD);
        assertThat(organizer.get("/api/me").body().get("role").asString()).isEqualTo("ORGANIZER");
        assertThat(organizer.get("/api/organizer/events").body().isEmpty()).as("owns no Events yet").isTrue();

        assertThat(organizer.post("/api/me/password",
                Map.of("currentPassword", TEMPORARY_PASSWORD, "newPassword", "organizer3-own-password")).status())
                .isEqualTo(204);
        assertThat(api.post("/api/auth/sign-in", Map.of("email", "organizer3@example.com", "password",
                TEMPORARY_PASSWORD)).status()).as("the temporary password").isEqualTo(401);
        api.signIn("organizer3@example.com", "organizer3-own-password");

        assertThat(admin.get("/api/admin/accounts").body().valueStream().map(a -> a.get("email").asString()))
                .contains("organizer3@example.com");
    }

    @Test
    void an_email_already_taken_whatever_its_case_is_refused() {
        ApiResponse taken = createOrganizer("Customer1@Example.com", "Someone", TEMPORARY_PASSWORD);

        assertThat(taken.status()).isEqualTo(409);
        assertThat(taken.body().get("message").asString()).isEqualTo("An account with this email already exists.");
        assertThat(roleOf(CUSTOMER_1.email())).as("the Customer stays a Customer").isEqualTo("CUSTOMER");
    }

    @Test
    void invalid_details_are_refused_field_by_field() {
        ApiResponse invalid = createOrganizer("not an email", " ", "short");

        assertThat(invalid.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(invalid)).containsExactlyInAnyOrder("email", "fullName", "temporaryPassword");
        assertThat(jdbc.sql("select count(*) from account where role = 'ORGANIZER'").query(Long.class).single())
                .isEqualTo(2);
    }

    @Test
    void the_account_list_shows_every_account_with_its_role_and_whether_it_is_locked() {
        JsonNode list = admin.get("/api/admin/accounts").body();

        assertThat(list.valueStream().map(a -> a.get("email").asString() + " " + a.get("role").asString() + " "
                + a.get("locked").asBoolean()))
                .containsExactly("customer1@example.com CUSTOMER false", "customer2@example.com CUSTOMER false",
                        "organizer1@example.com ORGANIZER false", "organizer2@example.com ORGANIZER false",
                        "admin@example.com ADMIN false");
    }

    private ApiResponse createOrganizer(String email, String fullName, String temporaryPassword) {
        return admin.post("/api/admin/organizers",
                Map.of("email", email, "fullName", fullName, "temporaryPassword", temporaryPassword));
    }

    private String roleOf(String email) {
        return jdbc.sql("select role from account where email = ?").param(email).query(String.class).single();
    }
}

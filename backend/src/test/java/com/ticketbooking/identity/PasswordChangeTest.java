package com.ticketbooking.identity;

import static com.ticketbooking.support.Responses.fieldsWithErrors;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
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
 * Every Account changes its own password by giving the current one; that ends all of its other
 * Sessions at once, while the Session it was changed from stays signed in (ADR 0006).
 */
@IntegrationTest
class PasswordChangeTest {

    private static final String NEW_PASSWORD = "a-new-password";

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void startFromTheSeed() {
        freshDatabase.reset();
    }

    @Test
    void changing_the_password_ends_the_other_sessions_at_once_and_keeps_this_one() {
        BrowserSession thisBrowser = customers.signIn(CUSTOMER_1);
        BrowserSession otherBrowser = customers.signIn(CUSTOMER_1);
        BrowserSession otherCustomer = customers.signIn(CUSTOMER_2);
        String oldHash = passwordHash(CUSTOMER_1.email());

        ApiResponse change = changePassword(thisBrowser, CUSTOMER_1.password(), NEW_PASSWORD);

        assertThat(change.status()).isEqualTo(204);
        assertThat(thisBrowser.get("/api/me").status()).as("this Session stays signed in").isEqualTo(200);
        assertThat(thisBrowser.refresh().status()).isEqualTo(200);
        assertThat(thisBrowser.get("/api/me").status()).isEqualTo(200);

        assertThat(otherBrowser.get("/api/me").status())
                .as("the other Session's access token has not expired, yet it is rejected").isEqualTo(401);
        assertThat(otherBrowser.refresh().status()).isEqualTo(401);

        assertThat(otherCustomer.get("/api/me").status()).as("other Accounts are untouched").isEqualTo(200);
        assertThat(signIn(CUSTOMER_1.email(), CUSTOMER_1.password()).status()).as("the old password").isEqualTo(401);
        assertThat(signIn(CUSTOMER_1.email(), NEW_PASSWORD).status()).isEqualTo(200);

        assertThat(passwordHash(CUSTOMER_1.email())).isNotEqualTo(oldHash).startsWith("$2")
                .doesNotContain(NEW_PASSWORD);
        assertThat(sessions(CUSTOMER_1.email())).as("the other one revoked; this one and the new sign-in active")
                .containsExactlyInAnyOrder(true, false, false);
        assertThat(sessions(CUSTOMER_2.email())).containsExactly(false);
    }

    @Test
    void a_wrong_current_password_is_refused_and_changes_nothing() {
        BrowserSession thisBrowser = customers.signIn(CUSTOMER_1);
        BrowserSession otherBrowser = customers.signIn(CUSTOMER_1);
        String oldHash = passwordHash(CUSTOMER_1.email());

        ApiResponse wrong = changePassword(thisBrowser, CUSTOMER_2.password(), NEW_PASSWORD);
        ApiResponse tooLong = changePassword(thisBrowser, "x".repeat(100), NEW_PASSWORD);

        assertThat(wrong.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(wrong)).containsExactly("currentPassword");
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(tooLong)).containsExactly("currentPassword");
        assertThat(otherBrowser.get("/api/me").status()).isEqualTo(200);
        assertThat(passwordHash(CUSTOMER_1.email())).isEqualTo(oldHash);
        assertThat(sessions(CUSTOMER_1.email())).as("no Session is revoked").containsExactly(false, false);
        assertThat(signIn(CUSTOMER_1.email(), CUSTOMER_1.password()).status()).isEqualTo(200);
        assertThat(signIn(CUSTOMER_1.email(), NEW_PASSWORD).status()).isEqualTo(401);
    }

    @Test
    void a_new_password_follows_the_registration_rule() {
        BrowserSession thisBrowser = customers.signIn(CUSTOMER_1);
        BrowserSession otherBrowser = customers.signIn(CUSTOMER_1);

        ApiResponse tooShort = changePassword(thisBrowser, CUSTOMER_1.password(), "1234567");
        ApiResponse missing = thisBrowser.post("/api/me/password", Map.of());

        assertThat(tooShort.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(tooShort)).containsExactly("newPassword");
        assertThat(missing.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(missing)).containsExactlyInAnyOrder("currentPassword", "newPassword");
        assertThat(otherBrowser.get("/api/me").status()).isEqualTo(200);
        assertThat(sessions(CUSTOMER_1.email())).as("no Session is revoked").containsExactly(false, false);
        assertThat(signIn(CUSTOMER_1.email(), CUSTOMER_1.password()).status()).isEqualTo(200);
    }

    @Test
    void a_registered_customer_changes_their_password_too_and_anonymous_visitors_cannot() {
        BrowserSession registered = api.register("an@example.com", "an-password", "Phạm An");

        assertThat(changePassword(registered, "an-password", NEW_PASSWORD).status()).isEqualTo(204);
        assertThat(signIn("an@example.com", NEW_PASSWORD).status()).isEqualTo(200);
        assertThat(api.post("/api/me/password", Map.of("currentPassword", NEW_PASSWORD, "newPassword", "whatever-else"))
                .status()).isEqualTo(401);
    }

    private static ApiResponse changePassword(BrowserSession session, String currentPassword, String newPassword) {
        return session.post("/api/me/password", Map.of("currentPassword", currentPassword, "newPassword", newPassword));
    }

    private String passwordHash(String email) {
        return jdbc.sql("select password_hash from account where email = ?").param(email).query(String.class).single();
    }

    /** Whether each of the Account's Sessions is revoked. */
    private List<Boolean> sessions(String email) {
        return jdbc.sql("""
                        select s.revoked_at is not null from account_session s join account a on a.id = s.account_id
                        where a.email = ?""")
                .param(email).query(Boolean.class).list();
    }

    private ApiResponse signIn(String email, String password) {
        return api.post("/api/auth/sign-in", Map.of("email", email, "password", password));
    }
}

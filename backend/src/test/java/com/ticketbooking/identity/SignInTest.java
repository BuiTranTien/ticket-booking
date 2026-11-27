package com.ticketbooking.identity;

import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Signing in with the two seeded demo accounts (ADR 0002). */
@IntegrationTest
class SignInTest {

    @Autowired
    ApiClient api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FreshDatabase freshDatabase;

    @BeforeEach
    void startWithoutSessions() {
        freshDatabase.reset();
    }

    @Test
    void both_seeded_customers_can_sign_in_and_are_recognised_by_their_session() {
        BrowserSession first = api.signIn(CUSTOMER_1.email(), CUSTOMER_1.password());
        BrowserSession second = api.signIn(CUSTOMER_2.email(), CUSTOMER_2.password());

        ApiResponse me1 = first.get("/api/me");
        ApiResponse me2 = second.get("/api/me");

        assertThat(me1.status()).isEqualTo(200);
        assertThat(me1.body().get("email").asString()).isEqualTo("customer1@example.com");
        assertThat(me2.status()).isEqualTo(200);
        assertThat(me2.body().get("email").asString()).isEqualTo("customer2@example.com");
        assertThat(jdbc.sql("""
                        select c.email from account_session s join account c on c.id = s.account_id
                        where s.revoked_at is null order by c.email""").query(String.class).list())
                .containsExactly("customer1@example.com", "customer2@example.com");
    }

    @Test
    void a_wrong_password_and_an_unknown_email_are_refused_alike() {
        ApiResponse wrongPassword = api.post("/api/auth/sign-in",
                Map.of("email", "customer1@example.com", "password", "customer2-password"));
        ApiResponse unknownEmail = api.post("/api/auth/sign-in",
                Map.of("email", "nobody@example.com", "password", "customer1-password"));

        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(unknownEmail.status()).isEqualTo(401);
        assertThat(wrongPassword.body()).isEqualTo(unknownEmail.body());
        assertThat(wrongPassword.setCookie(BrowserSession.REFRESH_COOKIE)).isEmpty();
        assertThat(jdbc.sql("select count(*) from account_session").query(Long.class).single())
                .as("no session is started").isZero();
    }

    @Test
    void the_email_is_matched_whatever_its_case() {
        ApiResponse response = api.post("/api/auth/sign-in",
                Map.of("email", "Customer1@Example.COM", "password", "customer1-password"));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("account").get("email").asString()).isEqualTo("customer1@example.com");
    }

    @Test
    void the_seed_holds_exactly_the_demo_accounts_with_bcrypt_password_hashes() {
        List<String> accounts = jdbc.sql("select email || ' ' || role from account order by email")
                .query(String.class).list();
        List<String> hashes = jdbc.sql("select password_hash from account").query(String.class).list();

        assertThat(accounts).containsExactly("admin@example.com ADMIN", "customer1@example.com CUSTOMER",
                "customer2@example.com CUSTOMER", "organizer1@example.com ORGANIZER", "organizer2@example.com ORGANIZER");
        assertThat(hashes).allSatisfy(hash -> assertThat(hash).startsWith("$2").doesNotContain("password"));
    }

    @Test
    void the_seeded_accounts_are_customers_with_full_names() {
        ApiResponse me1 = api.signIn(CUSTOMER_1.email(), CUSTOMER_1.password()).get("/api/me");
        ApiResponse me2 = api.signIn(CUSTOMER_2.email(), CUSTOMER_2.password()).get("/api/me");

        assertThat(me1.body().get("fullName").asString()).isEqualTo("Customer 1");
        assertThat(me1.body().get("role").asString()).isEqualTo("CUSTOMER");
        assertThat(me2.body().get("fullName").asString()).isEqualTo("Customer 2");
        assertThat(me2.body().get("role").asString()).isEqualTo("CUSTOMER");
        assertThat(jdbc.sql("select count(*) from account where locked_at is null and created_at is not null")
                .query(Long.class).single()).as("none is locked").isEqualTo(5);
    }
}

package com.ticketbooking.identity;

import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.TestCustomers;
import java.net.HttpCookie;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Access tokens last 15 minutes; a session lasts a fixed seven days that refreshing never extends (ADR 0002). */
@IntegrationTest
class SessionLifetimeTest {

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    Instant signedInAt;

    @BeforeEach
    void startAtTheDefaultInstant() {
        clock.reset();
        signedInAt = clock.instant();
    }

    @Test
    void sign_in_returns_an_access_token_for_15_minutes_and_a_refresh_cookie_for_seven_days() {
        ApiResponse response = api.post("/api/auth/sign-in", Map.of("email", CUSTOMER_1.email(), "password", CUSTOMER_1.password()));

        assertThat(response.status()).isEqualTo(200);
        assertThat(Instant.parse(response.body().get("accessTokenExpiresAt").asString()))
                .isEqualTo(Instant.parse("2030-01-01T09:15:00Z"));
        assertThat(Instant.parse(response.body().get("sessionExpiresAt").asString()))
                .isEqualTo(Instant.parse("2030-01-08T09:00:00Z"));
        assertThat(response.body().get("customer").get("email").asString()).isEqualTo(CUSTOMER_1.email());

        HttpCookie cookie = response.setCookie(BrowserSession.REFRESH_COOKIE).orElseThrow();
        assertThat(cookie.isHttpOnly()).as("scripts never see the refresh token").isTrue();
        assertThat(cookie.getPath()).isEqualTo("/api/auth");
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7).toSeconds());
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow()).contains("SameSite=Strict");
        assertThat(response.body().toString()).doesNotContain(cookie.getValue());
        assertThat(jdbc.sql("select count(*) from customer_session where refresh_token_hash = sha256(convert_to(?, 'UTF8'))")
                .param(cookie.getValue()).query(Long.class).single())
                .as("the session is stored with only a hash of its refresh token").isEqualTo(1);
    }

    @Test
    void an_access_token_is_accepted_for_15_minutes_and_rejected_after() {
        BrowserSession session = customers.signIn(CUSTOMER_1);

        clock.set(signedInAt.plus(Duration.ofMinutes(15)).minusSeconds(1));
        assertThat(session.get("/api/me").status()).isEqualTo(200);

        clock.set(signedInAt.plus(Duration.ofMinutes(15)).plusSeconds(1));
        assertThat(session.get("/api/me").status()).isEqualTo(401);
    }

    @Test
    void refreshing_issues_a_new_access_token_without_extending_the_session() {
        BrowserSession session = customers.signIn(CUSTOMER_1);
        Instant sessionEnd = signedInAt.plus(Duration.ofDays(7));

        clock.set(signedInAt.plus(Duration.ofDays(6)));
        ApiResponse refreshed = session.refresh();

        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(Instant.parse(refreshed.body().get("accessTokenExpiresAt").asString()))
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(15)));
        assertThat(Instant.parse(refreshed.body().get("sessionExpiresAt").asString())).isEqualTo(sessionEnd);
        assertThat(refreshed.setCookie(BrowserSession.REFRESH_COOKIE).orElseThrow().getMaxAge())
                .as("the cookie still expires with the session").isEqualTo(Duration.ofDays(1).toSeconds());
        assertThat(session.get("/api/me").status()).isEqualTo(200);

        clock.set(sessionEnd.minus(Duration.ofMinutes(5)));
        ApiResponse lastRefresh = session.refresh();
        assertThat(Instant.parse(lastRefresh.body().get("accessTokenExpiresAt").asString()))
                .as("an access token never outlives its session").isEqualTo(sessionEnd);
        assertThat(sessionExpiry(session)).as("the stored deadline never moved").isEqualTo(sessionEnd);
    }

    @Test
    void once_the_seven_days_are_over_refresh_fails_and_asks_to_sign_in_again() {
        BrowserSession session = customers.signIn(CUSTOMER_1);
        Instant sessionEnd = signedInAt.plus(Duration.ofDays(7));
        clock.set(sessionEnd.minusSeconds(1));
        assertThat(session.refresh().status()).isEqualTo(200);

        clock.set(sessionEnd);
        ApiResponse expired = session.refresh();

        assertThat(expired.status()).isEqualTo(401);
        assertThat(expired.body().get("message").asString()).isEqualTo("The session has ended. Please sign in again.");
        assertThat(expired.setCookie(BrowserSession.REFRESH_COOKIE).orElseThrow().getMaxAge())
                .as("the browser drops the dead refresh token").isZero();
        assertThat(session.get("/api/me").status()).isEqualTo(401);
        assertThat(sessionExpiry(session)).isEqualTo(sessionEnd);
    }

    @Test
    void refresh_without_a_refresh_token_or_with_an_unknown_one_fails() {
        ApiResponse missing = api.post("/api/auth/refresh", null);
        ApiResponse unknown = api.send("POST", "/api/auth/refresh", null,
                Map.of("Cookie", BrowserSession.REFRESH_COOKIE + "=not-a-refresh-token"));

        assertThat(missing.status()).isEqualTo(401);
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(unknown.body()).isEqualTo(missing.body());
    }

    @Test
    void a_forged_or_malformed_access_token_is_rejected() {
        BrowserSession session = customers.signIn(CUSTOMER_1);
        String[] parts = session.accessToken().split("\\.");
        String tampered = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();

        assertThat(api.send("GET", "/api/me", null, Map.of("Authorization", "Bearer " + tampered)).status()).isEqualTo(401);
        assertThat(api.send("GET", "/api/me", null, Map.of("Authorization", "Bearer nonsense")).status()).isEqualTo(401);
    }

    private Instant sessionExpiry(BrowserSession session) {
        return jdbc.sql("select expires_at from customer_session where refresh_token_hash = sha256(convert_to(?, 'UTF8'))")
                .param(session.refreshToken()).query(Timestamp.class).single().toInstant();
    }
}

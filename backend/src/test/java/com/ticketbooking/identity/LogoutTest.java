package com.ticketbooking.identity;

import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Case A-03: logout ends this browser's session immediately and leaves other sessions active. */
@IntegrationTest
class LogoutTest {

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @BeforeEach
    void startWithoutSessions() {
        freshDatabase.reset();
    }

    @Test
    void logout_rejects_the_sessions_unexpired_access_token_and_refresh_token_at_once() {
        BrowserSession thisBrowser = customers.signIn(CUSTOMER_1);
        BrowserSession otherBrowser = customers.signIn(CUSTOMER_1);
        assertThat(thisBrowser.get("/api/me").status()).isEqualTo(200);

        ApiResponse logout = thisBrowser.logout();

        assertThat(logout.status()).isEqualTo(204);
        assertThat(logout.setCookie(BrowserSession.REFRESH_COOKIE).orElseThrow().getMaxAge()).isZero();
        assertThat(thisBrowser.get("/api/me").status())
                .as("the access token has not expired, yet it is rejected").isEqualTo(401);
        assertThat(thisBrowser.refresh().status()).isEqualTo(401);

        assertThat(otherBrowser.get("/api/me").status()).as("the other session stays active").isEqualTo(200);
        assertThat(otherBrowser.refresh().status()).isEqualTo(200);
        assertThat(otherBrowser.get("/api/me").status()).isEqualTo(200);

        assertThat(revokedSessions()).hasSize(1);
        assertThat(activeSessions()).hasSize(1);
    }

    @Test
    void a_stale_access_token_sent_along_does_not_stop_logout() {
        BrowserSession session = customers.signIn(CUSTOMER_1);
        clock.advance(Duration.ofMinutes(20));

        ApiResponse logout = api.send("POST", "/api/auth/logout", null, Map.of(
                "Authorization", "Bearer " + session.accessToken(),
                "Cookie", BrowserSession.REFRESH_COOKIE + "=" + session.refreshToken()));

        assertThat(logout.status()).isEqualTo(204);
        assertThat(session.refresh().status()).isEqualTo(401);
        assertThat(revokedSessions()).hasSize(1);
    }

    @Test
    void logging_out_again_or_without_a_session_is_harmless() {
        BrowserSession session = customers.signIn(CUSTOMER_1);
        assertThat(session.logout().status()).isEqualTo(204);

        assertThat(session.logout().status()).isEqualTo(204);
        assertThat(api.post("/api/auth/logout", null).status()).isEqualTo(204);
    }

    private List<UUID> revokedSessions() {
        return jdbc.sql("select id from customer_session where revoked_at is not null").query(UUID.class).list();
    }

    private List<UUID> activeSessions() {
        return jdbc.sql("select id from customer_session where revoked_at is null").query(UUID.class).list();
    }
}

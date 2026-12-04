package com.ticketbooking.admin;

import static com.ticketbooking.support.SeedAccounts.ADMIN;
import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.Bookings;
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

/**
 * Locked Accounts (glossary, ADR 0006): locking ends all of an Account's Sessions at once and bars
 * sign-in until it is unlocked. It only bars sign-in: Holds and Pending Orders run to their
 * deadlines and a locked Organizer's Published Events stay on sale. Admins cannot be locked.
 */
@IntegrationTest
class AccountLockingTest {

    @Autowired
    ApiClient api;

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
    void locking_ends_every_session_at_once_and_bars_sign_in_until_unlocked() {
        BrowserSession thisBrowser = accounts.signIn(CUSTOMER_1);
        BrowserSession otherBrowser = accounts.signIn(CUSTOMER_1);
        BrowserSession otherCustomer = accounts.signIn(CUSTOMER_2);

        ApiResponse locked = lock(CUSTOMER_1);

        assertThat(locked.status()).isEqualTo(200);
        assertThat(locked.body().get("locked").asBoolean()).isTrue();
        assertThat(Instant.parse(locked.body().get("lockedAt").asString())).isEqualTo(clock.instant());
        for (BrowserSession session : List.of(thisBrowser, otherBrowser)) {
            assertThat(session.get("/api/me").status()).as("its access token").isEqualTo(401);
            assertThat(session.refresh().status()).as("its refresh token").isEqualTo(401);
        }
        ApiResponse signIn = signIn(CUSTOMER_1);
        assertThat(signIn.status()).isEqualTo(403);
        assertThat(signIn.body().get("message").asString()).isEqualTo("This account is locked.");
        assertThat(signIn.setCookie(BrowserSession.REFRESH_COOKIE)).as("no Session started").isEmpty();
        assertThat(api.post("/api/auth/sign-in", Map.of("email", CUSTOMER_1.email(), "password", "wrong-password"))
                .status()).as("a wrong password says nothing about the lock").isEqualTo(401);
        assertThat(otherCustomer.get("/api/me").status()).as("other Accounts stay signed in").isEqualTo(200);

        ApiResponse unlocked = unlock(CUSTOMER_1);

        assertThat(unlocked.status()).isEqualTo(200);
        assertThat(unlocked.body().get("locked").asBoolean()).isFalse();
        assertThat(thisBrowser.refresh().status()).as("ended Sessions stay ended").isEqualTo(401);
        assertThat(accounts.signIn(CUSTOMER_1).get("/api/me").status()).isEqualTo(200);
    }

    @Test
    void locking_an_admin_is_refused() {
        long adminId = id(ADMIN);

        ApiResponse refused = admin.post("/api/admin/accounts/" + adminId + "/lock", null);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().get("message").asString()).isEqualTo("Admins cannot be locked.");
        assertThat(admin.post("/api/admin/accounts/" + adminId + "/unlock", null).status()).isEqualTo(409);
        assertThat(admin.get("/api/me").status()).as("still signed in").isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from account where locked_at is not null").query(Long.class).single())
                .isZero();
    }

    @Test
    void an_account_that_does_not_exist_is_not_found() {
        assertThat(admin.post("/api/admin/accounts/999999/lock", null).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/accounts/999999/unlock", null).status()).isEqualTo(404);
    }

    @Test
    void locking_a_locked_account_again_changes_nothing() {
        Instant firstLock = clock.instant();
        lock(CUSTOMER_1);
        clock.advance(Duration.ofMinutes(1));

        ApiResponse again = lock(CUSTOMER_1);

        assertThat(again.status()).isEqualTo(200);
        assertThat(Instant.parse(again.body().get("lockedAt").asString())).isEqualTo(firstLock);
        assertThat(unlock(CUSTOMER_2).body().get("locked").asBoolean()).as("unlocking an unlocked one").isFalse();
    }

    @Test
    void a_locked_customers_hold_still_expires_at_its_deadline() {
        List<Long> seat = List.of(showSeat("A1"));
        Bookings.hold(accounts.signIn(CUSTOMER_1), seat);
        lock(CUSTOMER_1);
        BrowserSession other = accounts.signIn(CUSTOMER_2);

        clock.advance(Bookings.HOLD_DURATION.minusSeconds(1));
        assertThat(Bookings.acquire(other, seat).status()).as("still held just before the deadline").isEqualTo(409);

        clock.advance(Duration.ofSeconds(1));
        assertThat(Bookings.acquire(other, seat).status()).as("free at the deadline").isEqualTo(201);
    }

    @Test
    void a_locked_organizers_published_event_can_still_be_booked() {
        lock(ORGANIZER_1);

        assertThat(api.get("/api/events").body().get("items").valueStream().map(e -> e.get("name").asString()))
                .contains(EVENT_1);
        Bookings.paidOrder(accounts.signIn(CUSTOMER_1), List.of(showSeat("A1")));
    }

    private ApiResponse lock(Credentials account) {
        return admin.post("/api/admin/accounts/" + id(account) + "/lock", null);
    }

    private ApiResponse unlock(Credentials account) {
        return admin.post("/api/admin/accounts/" + id(account) + "/unlock", null);
    }

    private ApiResponse signIn(Credentials account) {
        return api.post("/api/auth/sign-in", Map.of("email", account.email(), "password", account.password()));
    }

    private long id(Credentials account) {
        return jdbc.sql("select id from account where email = ?").param(account.email()).query(Long.class).single();
    }

    /** A ShowSeat of Event 1 at Venue A, by its seat label. */
    private long showSeat(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss
                        join show s on s.id = ss.show_id join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id join seat st on st.id = ss.seat_id
                        where e.name = ? and v.name = ? and st.label = ?""")
                .params(EVENT_1, VENUE_A, label).query(Long.class).single();
    }
}

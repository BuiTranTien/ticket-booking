package com.ticketbooking.identity;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.Responses.fieldsWithErrors;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Self-registration (ADR 0006): it always creates a Customer and signs them straight in. */
@IntegrationTest
class RegistrationTest {

    @Autowired
    ApiClient api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FreshDatabase freshDatabase;

    @BeforeEach
    void startFromTheSeed() {
        freshDatabase.reset();
    }

    @Test
    void a_registered_visitor_is_a_signed_in_customer_who_can_book_straight_away() {
        BrowserSession session = api.register("Lan.Nguyen@Example.com", "lan-password", "Nguyễn Thị Lan");

        ApiResponse me = session.get("/api/me");
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.body().get("email").asString()).isEqualTo("lan.nguyen@example.com");
        assertThat(me.body().get("fullName").asString()).isEqualTo("Nguyễn Thị Lan");
        assertThat(me.body().get("role").asString()).isEqualTo("CUSTOMER");
        assertThat(session.refresh().status()).as("the Session is an ordinary one").isEqualTo(200);
        assertThat(jdbc.sql("""
                        select role, full_name, created_at = ? as created_now, locked_at is null as unlocked,
                               password_hash like '$2%' as bcrypt
                        from account where email = 'lan.nguyen@example.com'""")
                .param(Timestamp.from(MutableClock.DEFAULT_INSTANT))
                .query((rs, row) -> List.of(rs.getString("role"), rs.getString("full_name"), rs.getBoolean("created_now"),
                        rs.getBoolean("unlocked"), rs.getBoolean("bcrypt")))
                .single()).containsExactly("CUSTOMER", "Nguyễn Thị Lan", true, true, true);

        ApiResponse hold = session.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(),
                "showSeatIds", List.of(firstShowSeat())));
        assertThat(hold.status()).isEqualTo(201);
    }

    @Test
    void the_new_customer_signs_in_later_with_the_email_in_any_case() {
        api.register("minh@example.com", "minh-password", "Trần Minh").logout();

        ApiResponse signIn = api.post("/api/auth/sign-in", Map.of("email", "MINH@example.com", "password", "minh-password"));

        assertThat(signIn.status()).isEqualTo(200);
        assertThat(signIn.body().get("account").get("fullName").asString()).isEqualTo("Trần Minh");
    }

    @Test
    void an_email_already_taken_whatever_its_case_is_refused_and_changes_nothing() {
        api.register("hoa@example.com", "hoa-password", "Lê Hoa");

        ApiResponse seeded = api.post("/api/auth/register",
                Map.of("email", "Customer1@EXAMPLE.com", "password", "another-password", "fullName", "Impostor"));
        ApiResponse registered = api.post("/api/auth/register",
                Map.of("email", " HOA@example.com ", "password", "another-password", "fullName", "Impostor"));

        assertThat(seeded.status()).isEqualTo(409);
        assertThat(registered.status()).isEqualTo(409);
        assertThat(seeded.body()).isEqualTo(registered.body());
        assertThat(seeded.setCookie(BrowserSession.REFRESH_COOKIE)).as("nobody is signed in").isEmpty();
        assertThat(accounts()).containsExactly("admin@example.com", "customer1@example.com", "customer2@example.com",
                "hoa@example.com", "organizer1@example.com", "organizer2@example.com");
        assertThat(api.signIn("customer1@example.com", "customer1-password").get("/api/me").body()
                .get("fullName").asString()).as("the existing Account keeps its password and name").isEqualTo("Customer 1");
    }

    @Test
    void invalid_input_is_refused_with_an_error_for_each_field_and_creates_nothing() {
        ApiResponse invalid = api.post("/api/auth/register",
                Map.of("email", "not-an-email", "password", "short", "fullName", "   "));
        ApiResponse missing = api.post("/api/auth/register", Map.of());

        assertThat(invalid.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(invalid)).containsExactlyInAnyOrder("email", "password", "fullName");
        assertThat(missing.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(missing)).containsExactlyInAnyOrder("email", "password", "fullName");
        assertThat(invalid.setCookie(BrowserSession.REFRESH_COOKIE)).isEmpty();
        assertThat(accounts()).as("only the seeded Accounts").containsExactly("admin@example.com",
                "customer1@example.com", "customer2@example.com", "organizer1@example.com", "organizer2@example.com");
    }

    @Test
    void a_password_needs_at_least_8_characters_and_at_most_72_bytes() {
        assertThat(api.post("/api/auth/register", registration("seven@example.com", "1234567")).status())
                .isEqualTo(400);
        assertThat(api.post("/api/auth/register", registration("eight@example.com", "12345678")).status())
                .isEqualTo(201);
        // 24 Vietnamese letters of 3 bytes each: 72 bytes is the most BCrypt reads.
        assertThat(api.post("/api/auth/register", registration("long@example.com", "ệ".repeat(24))).status())
                .isEqualTo(201);
        ApiResponse tooLong = api.post("/api/auth/register", registration("longer@example.com", "ệ".repeat(24) + "a"));
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(fieldsWithErrors(tooLong)).containsExactly("password");
        assertThat(api.post("/api/auth/sign-in", Map.of("email", "long@example.com", "password", "ệ".repeat(24)))
                .status()).isEqualTo(200);
    }

    private static Map<String, String> registration(String email, String password) {
        return Map.of("email", email, "password", password, "fullName", "Test Person");
    }

    private List<String> accounts() {
        return jdbc.sql("select email from account order by email").query(String.class).list();
    }

    private long firstShowSeat() {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        join show s on s.id = ss.show_id join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ? and st.label = 'A1'
                        order by s.starts_at limit 1""")
                .params(EVENT_1, VENUE_A).query(Long.class).single();
    }
}

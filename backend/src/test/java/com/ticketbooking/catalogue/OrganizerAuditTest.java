package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Every Organizer change writes exactly one Audit Entry in its own transaction (ADR 0006): who made
 * it, what was done, to which Event or Show, when, and a summary. A change that fails, or a
 * request that changes nothing, writes none, and Audit Entries are never updated or deleted.
 */
@IntegrationTest
class OrganizerAuditTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};

    @Autowired
    TestCustomers accounts;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    BrowserSession organizer;
    long organizerId;
    long venue;

    @BeforeEach
    void signIn() {
        freshDatabase.reset();
        organizer = accounts.signIn(ORGANIZER_1);
        organizerId = jdbc.sql("select id from account where email = ?").param(ORGANIZER_1.email()).query(Long.class).single();
        venue = jdbc.sql("select id from venue where name = ?").param(VENUE_A).query(Long.class).single();
    }

    @Test
    void each_organizer_change_writes_exactly_one_audit_entry() {
        long event = organizer.post("/api/organizer/events", Map.of("name", "Rooftop cinema")).body().get("id").asLong();
        assertLatest("EVENT_CREATED", "EVENT", event, "Created Draft \"Rooftop cinema\"");

        organizer.send("PUT", "/api/organizer/events/" + event,
                Map.of("name", "Rooftop cinema", "description", "Films under the stars.", "genre", "OTHER"));
        assertLatest("EVENT_UPDATED", "EVENT", event, "description: \"\" → \"Films under the stars.\"; genre: none → OTHER");

        ApiResponse image = organizer.upload("/api/organizer/events/" + event + "/image", "image", "p.png", "image/png", PNG);
        assertLatest("EVENT_IMAGE_CHANGED", "EVENT", event, "image: none → " + image.body().get("imageUrl").asString());

        ApiResponse created = organizer.post("/api/organizer/events/" + event + "/shows", show("2030-02-01T19:00", 1000));
        long show = created.body().get("shows").get(0).get("id").asLong();
        assertLatest("SHOW_CREATED", "SHOW", show, "Created Show of Event " + event
                + ": Sân khấu Tràng An, 2030-02-01 19:00 to 2030-02-01 21:00, Standard 1000 VND, Premium 2000 VND");

        organizer.send("PUT", "/api/organizer/shows/" + show, show("2030-02-01T19:00", 1500));
        assertLatest("SHOW_UPDATED", "SHOW", show, "Standard price: 1000 → 1500");

        organizer.post("/api/organizer/events/" + event + "/publish", null);
        assertLatest("EVENT_PUBLISHED", "EVENT", event, "Published");

        organizer.post("/api/organizer/events/" + event + "/unpublish", null);
        assertLatest("EVENT_UNPUBLISHED", "EVENT", event, "Unpublished");

        organizer.send("DELETE", "/api/organizer/shows/" + show, null);
        assertLatest("SHOW_REMOVED", "SHOW", show, "Removed Show of Event " + event
                + ": Sân khấu Tràng An, 2030-02-01 19:00 to 2030-02-01 21:00, Standard 1500 VND, Premium 2000 VND");

        assertThat(actions()).containsExactly("EVENT_CREATED", "EVENT_UPDATED", "EVENT_IMAGE_CHANGED", "SHOW_CREATED",
                "SHOW_UPDATED", "EVENT_PUBLISHED", "EVENT_UNPUBLISHED", "SHOW_REMOVED");
    }

    @Test
    void a_change_that_fails_or_changes_nothing_writes_no_audit_entry() {
        long event = organizer.post("/api/organizer/events", Map.of("name", "Rooftop cinema")).body().get("id").asLong();
        organizer.post("/api/organizer/events/" + event + "/shows", show("2030-02-01T19:00", 1000));
        int before = actions().size();

        assertThat(organizer.post("/api/organizer/events/" + event + "/publish", null).status()).isEqualTo(409);
        assertThat(organizer.post("/api/organizer/events/" + event + "/shows", show("2030-02-01T20:00", 1000)).status())
                .as("overlapping, refused by the database").isEqualTo(409);
        assertThat(organizer.send("PUT", "/api/organizer/events/" + event, Map.of("name", "Rooftop cinema")).status())
                .as("the same details").isEqualTo(200);
        assertThat(organizer.post("/api/organizer/events/" + event + "/unpublish", null).status())
                .as("already a Draft").isEqualTo(200);

        assertThat(actions()).hasSize(before);
        assertThat(jdbc.sql("select count(*) from show where event_id = ?").param(event).query(Integer.class).single())
                .isEqualTo(1);
    }

    @Test
    void audit_entries_are_never_updated_or_deleted() {
        organizer.post("/api/organizer/events", Map.of("name", "Rooftop cinema"));

        assertThatThrownBy(() -> jdbc.sql("update audit_entry set summary = 'nothing happened'").update())
                .hasMessageContaining("Audit Entries are never updated or deleted");
        assertThatThrownBy(() -> jdbc.sql("delete from audit_entry").update())
                .hasMessageContaining("Audit Entries are never updated or deleted");
        assertThat(actions()).containsExactly("EVENT_CREATED");
    }

    private void assertLatest(String action, String targetType, long target, String summary) {
        String latest = jdbc.sql("""
                        select actor_id || ' ' || action || ' ' || target_type || ' ' || target_id || ' ' || created_at
                               || ' | ' || summary
                        from audit_entry order by id desc limit 1""")
                .query(String.class).single();
        String at = jdbc.sql("select ?::timestamptz::text").param(java.sql.Timestamp.from(clock.instant()))
                .query(String.class).single();
        assertThat(latest).isEqualTo(organizerId + " " + action + " " + targetType + " " + target + " " + at + " | " + summary);
    }

    private List<String> actions() {
        return jdbc.sql("select action from audit_entry order by id").query(String.class).list();
    }

    private Map<String, Object> show(String startsAt, long standard) {
        return Map.of("venueId", venue, "startsAt", startsAt, "endsAt", startsAt.substring(0, 11) + "21:00",
                "standardPrice", standard, "premiumPrice", 2000);
    }
}

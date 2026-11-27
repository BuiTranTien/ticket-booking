package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedAccounts.ORGANIZER_2;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_2;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.OwnershipIsolation;
import com.ticketbooking.support.TestCustomers;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * An Organizer only ever sees or changes the Events it owns (ADR 0007): another Organizer's Event
 * or Show answers exactly as one that does not exist (ADR 0002), for reads and changes alike.
 */
@IntegrationTest
class OrganizerOwnershipTest {

    @Autowired
    TestCustomers accounts;

    @Autowired
    JdbcClient jdbc;

    BrowserSession owner;
    BrowserSession other;
    long event;
    long show;
    long unknownEvent;
    long unknownShow;

    @BeforeEach
    void signInBothOrganizers() {
        owner = accounts.signIn(ORGANIZER_1);
        other = accounts.signIn(ORGANIZER_2);
        event = jdbc.sql("select id from event where name = ?").param(EVENT_1).query(Long.class).single();
        show = jdbc.sql("""
                        select s.id from show s join venue v on v.id = s.venue_id
                        where s.event_id = ? and v.name = ?""")
                .params(event, VENUE_A).query(Long.class).single();
        unknownEvent = jdbc.sql("select max(id) + 1000 from event").query(Long.class).single();
        unknownShow = jdbc.sql("select max(id) + 1000 from show").query(Long.class).single();
    }

    @Test
    void each_organizer_lists_only_its_own_events() {
        JsonNode first = owner.get("/api/organizer/events").body();
        JsonNode second = other.get("/api/organizer/events").body();

        assertThat(first.valueStream().map(e -> e.get("name").asString())).contains(EVENT_1).doesNotContain(EVENT_2);
        assertThat(second.valueStream().map(e -> e.get("name").asString())).contains(EVENT_2).doesNotContain(EVENT_1);
    }

    @Test
    void another_organizers_event_reads_as_not_found() {
        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/organizer/events/" + id), owner, other, event, unknownEvent);
        assertThat(own.body().get("name").asString()).isEqualTo(EVENT_1);

        OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/organizer/events/" + id + "/revenue"), owner, other, event, unknownEvent);
        OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/organizer/shows/" + id), owner, other, show, unknownShow);
    }

    @Test
    void another_organizers_event_and_shows_cannot_be_changed() {
        String before = state();

        assertThat(other.send("PUT", "/api/organizer/events/" + event,
                Map.of("name", "Taken over", "description", "Mine", "genre", "OTHER")).status()).isEqualTo(404);
        assertThat(other.post("/api/organizer/events/" + event + "/unpublish", null).status()).isEqualTo(404);
        assertThat(other.post("/api/organizer/events/" + event + "/publish", null).status()).isEqualTo(404);
        assertThat(other.post("/api/organizer/events/" + event + "/shows", Map.of("venueId", 1,
                "startsAt", "2030-03-01T19:00", "endsAt", "2030-03-01T21:00", "standardPrice", 1000,
                "premiumPrice", 2000)).status()).isEqualTo(404);
        assertThat(other.send("PUT", "/api/organizer/shows/" + show, Map.of("venueId", 1,
                "startsAt", "2030-03-01T19:00", "endsAt", "2030-03-01T21:00", "standardPrice", 1000,
                "premiumPrice", 2000)).status()).isEqualTo(404);
        assertThat(other.send("DELETE", "/api/organizer/shows/" + show, null).status()).isEqualTo(404);

        assertThat(state()).as("nothing changed").isEqualTo(before);
        assertThat(jdbc.sql("select count(*) from audit_entry").query(Long.class).single()).isZero();
    }

    /** Every Event and Show with what an Organizer can change of them, one line per row. */
    private String state() {
        return String.join("\n", jdbc.sql("""
                        select row(e.id, e.name, e.description, e.genre, e.status, e.image_url)::text from event e
                        union all select row(s.id, s.venue_id, s.starts_at, s.ends_at)::text from show s
                        union all select row(ss.id, ss.price)::text from show_seat ss
                        order by 1""")
                .query(String.class).list());
    }
}

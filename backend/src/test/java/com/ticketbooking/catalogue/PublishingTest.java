package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.Responses;
import com.ticketbooking.support.TestCustomers;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Creating, editing, publishing and unpublishing Events (ADR 0007). Publishing needs a name,
 * description, Genre and a Show that has not started. Unpublishing returns the Event to Draft: it
 * leaves the catalogue and blocks new Holds, while existing Holds and Pending Orders proceed.
 */
@IntegrationTest
class PublishingTest {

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

    BrowserSession organizer;

    @BeforeEach
    void signIn() {
        freshDatabase.reset();
        organizer = accounts.signIn(ORGANIZER_1);
    }

    @Test
    void a_new_event_is_a_draft_that_may_lack_its_description_and_genre() {
        ApiResponse created = organizer.post("/api/organizer/events", Map.of("name", "  Rooftop cinema  "));

        assertThat(created.status()).isEqualTo(201);
        JsonNode event = created.body();
        assertThat(created.headers().firstValue("Location")).hasValue("/api/organizer/events/" + event.get("id").asLong());
        assertThat(event.get("name").asString()).isEqualTo("Rooftop cinema");
        assertThat(event.get("status").asString()).isEqualTo("DRAFT");
        assertThat(event.get("description").asString()).isEmpty();
        assertThat(event.get("genre").isNull()).isTrue();
        assertThat(event.get("publishable").asBoolean()).isFalse();
        assertThat(event.get("missingForPublishing").valueStream().map(JsonNode::asString))
                .containsExactly("a description", "a Genre", "a Show that has not started");
        assertThat(organizer.get("/api/organizer/events").body().get(0).get("name").asString()).isEqualTo("Rooftop cinema");
        assertThat(catalogueNames()).doesNotContain("Rooftop cinema");

        assertThat(Responses.fieldsWithErrors(organizer.post("/api/organizer/events", Map.of("name", " "))))
                .containsExactly("name");
    }

    @Test
    void an_events_details_can_be_edited_at_any_time() {
        long event = eventId(EVENT_1);

        ApiResponse edited = organizer.send("PUT", "/api/organizer/events/" + event,
                Map.of("name", "Autumn Concert", "description", "Strings and piano.", "genre", "CONCERT"));

        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.body().get("status").asString()).as("still Published").isEqualTo("PUBLISHED");
        assertThat(catalogueNames()).contains("Autumn Concert").doesNotContain(EVENT_1);

        Map<String, Object> withoutGenre = new HashMap<>(Map.of("name", "Autumn Concert", "description", "Strings."));
        withoutGenre.put("genre", null);
        assertThat(Responses.fieldsWithErrors(organizer.send("PUT", "/api/organizer/events/" + event, withoutGenre)))
                .as("a Published Event keeps its Genre").containsExactly("genre");
        assertThat(Responses.fieldsWithErrors(organizer.send("PUT", "/api/organizer/events/" + event,
                Map.of("name", "Autumn Concert", "description", "", "genre", "CONCERT"))))
                .as("and its description").containsExactly("description");
        assertThat(organizer.get("/api/organizer/events/" + event).body().get("description").asString())
                .isEqualTo("Strings and piano.");
    }

    @Test
    void publishing_without_the_required_fields_or_a_future_show_is_rejected() {
        long event = organizer.post("/api/organizer/events", Map.of("name", "Rooftop cinema")).body().get("id").asLong();

        assertRefused(event, "The Event cannot be published without a description, a Genre, a Show that has not started.");

        organizer.send("PUT", "/api/organizer/events/" + event,
                Map.of("name", "Rooftop cinema", "description", "Films under the stars.", "genre", "OTHER"));
        assertRefused(event, "The Event cannot be published without a Show that has not started.");

        long venue = jdbc.sql("select id from venue where name = ?").param(VENUE_A).query(Long.class).single();
        organizer.post("/api/organizer/events/" + event + "/shows", Map.of("venueId", venue,
                "startsAt", "2030-01-01T16:10", "endsAt", "2030-01-01T18:00", "standardPrice", 1000, "premiumPrice", 2000));
        clock.set(Instant.parse("2030-01-01T09:10:00Z")); // 16:10 at the Venue: the Show has started.
        assertRefused(event, "The Event cannot be published without a Show that has not started.");

        clock.set(Instant.parse("2030-01-01T09:09:59Z"));
        ApiResponse published = organizer.post("/api/organizer/events/" + event + "/publish", null);

        assertThat(published.status()).isEqualTo(200);
        assertThat(published.body().get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(catalogueNames()).contains("Rooftop cinema");
        assertThat(organizer.post("/api/organizer/events/" + event + "/publish", null).status())
                .as("publishing again changes nothing").isEqualTo(200);
    }

    @Test
    void unpublishing_hides_the_event_and_blocks_new_holds_while_an_existing_hold_still_checks_out_and_pays() {
        long event = eventId(EVENT_1);
        long show = jdbc.sql("""
                        select s.id from show s join venue v on v.id = s.venue_id where s.event_id = ? and v.name = ?""")
                .params(event, VENUE_A).query(Long.class).single();
        List<Long> seats = jdbc.sql("select id from show_seat where show_id = ? order by id limit 3").param(show)
                .query(Long.class).list();
        BrowserSession holding = accounts.signIn(CUSTOMER_1);
        JsonNode hold = Bookings.hold(holding, seats.subList(0, 1));

        ApiResponse unpublished = organizer.post("/api/organizer/events/" + event + "/unpublish", null);

        assertThat(unpublished.status()).isEqualTo(200);
        assertThat(unpublished.body().get("status").asString()).isEqualTo("DRAFT");
        assertThat(catalogueNames()).doesNotContain(EVENT_1);
        assertThat(api.get("/api/shows/" + show).status()).isEqualTo(404);
        assertThat(Bookings.acquire(accounts.signIn(CUSTOMER_2), seats.subList(1, 2)).status())
                .as("no new Hold").isEqualTo(400);
        assertThat(organizer.get("/api/organizer/shows/" + show).status()).as("its Organizer still previews it")
                .isEqualTo(200);

        long order = Bookings.checkout(holding, hold);
        Bookings.pay(holding, order);
        assertThat(holding.get("/api/orders/" + order + "/tickets").body().get("tickets").size()).isEqualTo(1);
        assertThat(organizer.post("/api/organizer/events/" + event + "/unpublish", null).status())
                .as("unpublishing again changes nothing").isEqualTo(200);
    }

    private void assertRefused(long event, String message) {
        ApiResponse refused = organizer.post("/api/organizer/events/" + event + "/publish", null);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().get("message").asString()).isEqualTo(message);
        assertThat(organizer.get("/api/organizer/events/" + event).body().get("status").asString()).isEqualTo("DRAFT");
    }

    private List<String> catalogueNames() {
        return api.get("/api/events?size=50").body().get("items").valueStream().map(e -> e.get("name").asString()).toList();
    }

    private long eventId(String name) {
        return jdbc.sql("select id from event where name = ?").param(name).query(Long.class).single();
    }
}

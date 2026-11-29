package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedCatalogue.DRAFT;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_2;
import static com.ticketbooking.support.SeedCatalogue.HA_NOI;
import static com.ticketbooking.support.SeedCatalogue.HO_CHI_MINH_CITY;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.Responses;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * One Event of the public catalogue (G-05), {@code GET /api/events/{eventId}}: exactly the Event
 * as {@code GET /api/events} lists it for the same search, or Not Found where the list would
 * not have it.
 */
@IntegrationTest
class CatalogueEventTest {

    @Autowired
    ApiClient api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    FreshDatabase freshDatabase;

    @AfterEach
    void restoreFreshData() {
        freshDatabase.reset();
    }

    @Test
    void g05_an_event_is_exactly_as_the_catalogue_lists_it() {
        JsonNode event = get(EVENT_1);

        assertThat(event).isEqualTo(listed(EVENT_1));
        assertThat(event.get("name").asString()).isEqualTo(EVENT_1);
        assertThat(venues(event)).containsExactly(VENUE_A, VENUE_B);
        assertThat(get(EVENT_2)).isEqualTo(listed(EVENT_2));
    }

    @Test
    void g05_the_search_narrows_the_shows_as_it_does_in_the_catalogue() {
        String[][] searches = {
                {"city", HA_NOI},
                {"city", HO_CHI_MINH_CITY},
                {"from", "2030-01-09"},
                {"to", "2030-01-08"},
                {"from", "2030-01-08", "to", "2030-01-09"},
                {"q", "QUARTET", "genre", "CONCERT", "city", HO_CHI_MINH_CITY},
        };
        for (String[] search : searches) {
            assertThat(get(EVENT_1, search)).as(String.join(" ", search)).isEqualTo(listed(EVENT_1, search));
        }
        assertThat(venues(get(EVENT_1, "city", HA_NOI))).containsExactly(VENUE_A);
        assertThat(venues(get(EVENT_1, "from", "2030-01-09"))).containsExactly(VENUE_B);
        assertThat(venues(get(EVENT_1, "city", "  " + HA_NOI + "  ", "q", "  "))).as("trimmed, blank is no filter")
                .containsExactly(VENUE_A);
    }

    @Test
    void g05_an_event_with_no_matching_show_is_not_found() {
        assertNotFound(EVENT_1, "q", "sleeper carriage");
        assertNotFound(EVENT_1, "genre", "THEATRE");
        assertNotFound(EVENT_1, "city", "Đà Nẵng");
        assertNotFound(EVENT_1, "from", "2030-01-10");
        assertNotFound(EVENT_1, "city", HA_NOI, "from", "2030-01-09");
    }

    @Test
    void g05_a_draft_event_is_not_found_exactly_like_an_event_that_does_not_exist() {
        long unknown = jdbc.sql("select max(id) + 1 from event").query(Long.class).single();

        ApiResponse draft = api.get("/api/events/" + eventId(DRAFT));

        assertThat(draft.status()).isEqualTo(404);
        Responses.assertIndistinguishable(draft, api.get("/api/events/" + unknown), "a Draft Event");
        assertThat(api.get("/api/events/" + eventId(DRAFT) + "?genre=CONCERT").status())
                .as("whatever the search").isEqualTo(404);
    }

    @Test
    void g05_an_event_is_not_found_once_its_last_show_ends() {
        Instant lastShowEnds = Instant.parse("2030-01-09T15:00:00Z");

        clock.set(Instant.parse("2030-01-08T15:00:00Z"));
        assertThat(venues(get(EVENT_1))).as("an ended Show is not listed").containsExactly(VENUE_B);

        clock.set(lastShowEnds.minusMillis(1));
        assertThat(api.get(path(EVENT_1)).status()).isEqualTo(200);
        clock.set(lastShowEnds);
        assertNotFound(EVENT_1);
    }

    @Test
    void g05_malformed_requests_are_rejected() {
        long event = eventId(EVENT_1);
        assertBadRequest("/api/events/" + event + "?genre=FESTIVAL", "Invalid value for 'genre'.");
        assertBadRequest("/api/events/" + event + "?from=8-1-2030", "Invalid value for 'from'.");
        assertBadRequest("/api/events/" + event + "?from=2030-01-10&to=2030-01-09", "The date range ends before it starts.");
        assertThat(api.get("/api/events/abc").status()).isEqualTo(400);
    }

    // --- helpers -------------------------------------------------------------------------------

    /** {@code GET /api/events/{id}} of the Event {@code name} with these query parameters, as name, value... */
    private JsonNode get(String name, String... parameters) {
        ApiResponse response = api.get(path(name, parameters));
        assertThat(response.status()).as("GET " + path(name, parameters)).isEqualTo(200);
        return response.body();
    }

    /** The Event {@code name} as {@code GET /api/events} lists it with these query parameters. */
    private JsonNode listed(String name, String... parameters) {
        ApiResponse response = api.get("/api/events" + query(parameters, "size", "50"));
        assertThat(response.status()).isEqualTo(200);
        return response.body().get("items").valueStream()
                .filter(event -> event.get("name").asString().equals(name)).findFirst().orElseThrow();
    }

    private void assertNotFound(String name, String... parameters) {
        assertThat(api.get(path(name, parameters)).status()).as("GET " + path(name, parameters)).isEqualTo(404);
    }

    private void assertBadRequest(String path, String message) {
        ApiResponse response = api.get(path);
        assertThat(response.status()).as(path).isEqualTo(400);
        assertThat(response.body().get("message").asString()).as(path).isEqualTo(message);
    }

    private String path(String name, String... parameters) {
        return "/api/events/" + eventId(name) + query(parameters);
    }

    private static String query(String[] parameters, String... more) {
        List<String> all = new ArrayList<>(List.of(parameters));
        all.addAll(List.of(more));
        StringBuilder query = new StringBuilder();
        for (int i = 0; i < all.size(); i += 2) {
            query.append(i == 0 ? "?" : "&").append(all.get(i)).append('=')
                    .append(URLEncoder.encode(all.get(i + 1), StandardCharsets.UTF_8));
        }
        return query.toString();
    }

    private static List<String> venues(JsonNode event) {
        return event.get("shows").valueStream().map(show -> show.get("venue").get("name").asString()).toList();
    }

    private long eventId(String name) {
        return jdbc.sql("select id from event where name = ?").param(name).query(Long.class).single();
    }
}

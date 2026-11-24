package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedCatalogue.CONFERENCE;
import static com.ticketbooking.support.SeedCatalogue.DRAFT;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_2;
import static com.ticketbooking.support.SeedCatalogue.HA_NOI;
import static com.ticketbooking.support.SeedCatalogue.HO_CHI_MINH_CITY;
import static com.ticketbooking.support.SeedCatalogue.OTHER;
import static com.ticketbooking.support.SeedCatalogue.SPORTS;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Searching the public catalogue (#39): keyword, Genre, city and Venue-local dates, alone and
 * combined, over Published Events that still have a Show that has not ended, one page at a time.
 * The seed's first Shows, in Vietnam (UTC+7): {@value #SEEDED_FIRST_SHOWS}.
 */
@IntegrationTest
class CatalogueSearchTest {

    static final String SEEDED_FIRST_SHOWS = "Other 4 Jan, Event 1 8 Jan, Sports 11 Jan, Event 2 15 Jan, Conference 22 Jan";

    @Autowired
    ApiClient api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    Catalogue catalogue;

    @Autowired
    FreshDatabase freshDatabase;

    @AfterEach
    void restoreFreshData() {
        freshDatabase.reset();
    }

    @Test
    void g01_the_keyword_matches_names_and_descriptions_ignoring_case_including_vietnamese_letters() {
        assertThat(names(search("q", "HÒA NHẠC"))).as("name, upper case").containsExactly(EVENT_1);
        assertThat(names(search("q", "sleeper carriage"))).as("description").containsExactly(EVENT_2);
        assertThat(names(search("q", "  STAND-UP  "))).as("trimmed, any case").containsExactly(OTHER);
        assertThat(names(search("q", "DAY"))).as("a word in two descriptions").containsExactly(SPORTS, CONFERENCE);
        assertThat(names(search("q", "%"))).as("LIKE wildcards match literally").isEmpty();
        assertThat(names(search("q", "_"))).isEmpty();
        assertThat(names(search("q", "Line-up"))).as("only the Draft Event says this").isEmpty();
        assertThat(names(search("q", ""))).as("a blank keyword is no filter").hasSize(5);
    }

    @Test
    void g01_the_genre_filter_returns_only_published_events_of_that_genre() {
        assertThat(names(search("genre", "CONCERT"))).as("the Draft Concert is not listed").containsExactly(EVENT_1);
        assertThat(names(search("genre", "THEATRE"))).containsExactly(EVENT_2);
        assertThat(names(search("genre", "SPORTS"))).containsExactly(SPORTS);
        assertThat(names(search("genre", "CONFERENCE"))).containsExactly(CONFERENCE);
        assertThat(names(search("genre", "OTHER"))).containsExactly(OTHER);
    }

    @Test
    void g01_the_city_filter_lists_events_with_a_show_in_that_city_and_only_those_shows() {
        JsonNode haNoi = search("city", HA_NOI);
        assertThat(names(haNoi)).containsExactly(OTHER, EVENT_1, EVENT_2, CONFERENCE);
        assertThat(venues(haNoi)).allSatisfy((event, venues) -> assertThat(venues).containsOnly(VENUE_A));

        JsonNode hoChiMinhCity = search("city", HO_CHI_MINH_CITY);
        assertThat(names(hoChiMinhCity)).containsExactly(EVENT_1, SPORTS, EVENT_2, CONFERENCE);
        assertThat(venues(hoChiMinhCity)).allSatisfy((event, venues) -> assertThat(venues).containsOnly(VENUE_B));

        assertThat(names(search("city", "Đà Nẵng"))).isEmpty();
    }

    @Test
    void g01_the_cities_are_those_of_the_venues() {
        ApiResponse response = api.get("/api/cities");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().valueStream().map(JsonNode::asString)).containsExactly(HA_NOI, HO_CHI_MINH_CITY);
    }

    @Test
    void g01_the_date_range_includes_both_ends_and_lists_only_the_shows_within_it() {
        JsonNode week = search("from", "2030-01-08", "to", "2030-01-15");

        assertThat(names(week)).containsExactly(EVENT_1, SPORTS, EVENT_2);
        assertThat(venues(week)).containsExactly(
                Map.entry(EVENT_1, List.of(VENUE_A, VENUE_B)),
                Map.entry(SPORTS, List.of(VENUE_B)),
                Map.entry(EVENT_2, List.of(VENUE_A)));
        assertThat(names(search("from", "2030-01-16"))).as("from only").containsExactly(EVENT_2, CONFERENCE);
        assertThat(names(search("to", "2030-01-04"))).as("to only").containsExactly(OTHER);
        assertThat(names(search("from", "2030-01-05", "to", "2030-01-07"))).isEmpty();
    }

    @Test
    void g01_the_date_range_uses_the_shows_date_at_its_venue_not_in_utc() {
        // 00:30 on 1 March in Vietnam is still 28 February in UTC.
        Instant startsAt = Instant.parse("2030-02-28T17:30:00Z");
        long sports = eventId(SPORTS);
        catalogue.createShow(sports, venueId(VENUE_B), startsAt, startsAt.plusSeconds(3600), new CategoryPrices(1, 2));

        JsonNode march = search("from", "2030-03-01", "to", "2030-03-01");
        assertThat(names(march)).containsExactly(SPORTS);
        assertThat(march.get("items").get(0).get("shows").get(0).get("startsAt").asString())
                .isEqualTo("2030-02-28T17:30:00Z");
        assertThat(names(search("from", "2030-02-28", "to", "2030-02-28"))).isEmpty();
    }

    @Test
    void g01_filters_combine_and_each_narrows_the_list() {
        assertThat(names(search("genre", "CONFERENCE", "city", HO_CHI_MINH_CITY))).containsExactly(CONFERENCE);
        assertThat(names(search("genre", "SPORTS", "city", HA_NOI))).isEmpty();
        assertThat(names(search("city", HA_NOI, "from", "2030-01-10", "to", "2030-01-31")))
                .containsExactly(EVENT_2, CONFERENCE);
        assertThat(names(search("q", "comed", "genre", "OTHER", "city", HA_NOI, "from", "2030-01-04", "to", "2030-01-04")))
                .containsExactly(OTHER);
        assertThat(names(search("q", "comed", "genre", "CONCERT"))).isEmpty();

        JsonNode conferenceInHaNoi = search("q", "workshops", "city", HA_NOI);
        assertThat(venues(conferenceInHaNoi)).containsExactly(Map.entry(CONFERENCE, List.of(VENUE_A)));
    }

    @Test
    void g02_a_draft_event_never_appears_whatever_the_search() {
        assertThat(names(search())).doesNotContain(DRAFT);
        assertThat(names(search("q", "Jazz"))).isEmpty();
        assertThat(names(search("genre", "CONCERT", "city", HO_CHI_MINH_CITY, "from", "2030-01-30", "to", "2030-01-30")))
                .isEmpty();
    }

    @Test
    void g03_an_event_leaves_the_catalogue_when_its_last_show_ends() {
        Instant eventOneLastShowEnds = Instant.parse("2030-01-09T15:00:00Z");

        clock.set(Instant.parse("2030-01-08T13:00:00Z"));
        JsonNode firstShowPlaying = event(search(), EVENT_1);
        assertThat(firstShowPlaying.get("shows").size()).as("a started Show is listed until it ends").isEqualTo(2);
        assertThat(firstShowPlaying.get("shows").get(0).get("salesOpen").asBoolean()).isFalse();

        clock.set(Instant.parse("2030-01-08T15:00:00Z"));
        assertThat(event(search(), EVENT_1).get("shows").size()).as("an ended Show is not listed").isEqualTo(1);

        clock.set(eventOneLastShowEnds.minusMillis(1));
        assertThat(names(search())).contains(EVENT_1);
        clock.set(eventOneLastShowEnds);
        assertThat(names(search())).as("a Past Event").doesNotContain(EVENT_1).containsExactly(SPORTS, EVENT_2, CONFERENCE);
        assertThat(names(search("q", "quartet"))).isEmpty();

        clock.set(Instant.parse("2030-02-01T00:00:00Z"));
        assertThat(search().get("totalItems").asInt()).as("every seeded Show has ended").isZero();
        assertThat(search().get("items").size()).isZero();
    }

    @Test
    void g04_results_come_one_page_at_a_time() {
        JsonNode first = search("size", "2");
        JsonNode second = search("size", "2", "page", "1");
        JsonNode third = search("size", "2", "page", "2");
        JsonNode beyond = search("size", "2", "page", "3");

        assertThat(names(first)).containsExactly(OTHER, EVENT_1);
        assertThat(names(second)).containsExactly(SPORTS, EVENT_2);
        assertThat(names(third)).containsExactly(CONFERENCE);
        assertThat(names(beyond)).isEmpty();
        for (JsonNode page : List.of(first, second, third, beyond)) {
            assertThat(page.get("size").asInt()).isEqualTo(2);
            assertThat(page.get("totalItems").asInt()).isEqualTo(5);
            assertThat(page.get("totalPages").asInt()).isEqualTo(3);
        }
        assertThat(second.get("page").asInt()).isEqualTo(1);
        assertThat(event(first, EVENT_1).get("shows").size()).as("a page holds whole Events").isEqualTo(2);

        JsonNode filtered = search("city", HA_NOI, "size", "3", "page", "1");
        assertThat(names(filtered)).containsExactly(CONFERENCE);
        assertThat(filtered.get("totalItems").asInt()).isEqualTo(4);
        assertThat(filtered.get("totalPages").asInt()).isEqualTo(2);
    }

    @Test
    void g04_malformed_searches_are_rejected() {
        assertBadRequest("/api/events?genre=FESTIVAL", "Invalid value for 'genre'.");
        assertBadRequest("/api/events?genre=concert", "Invalid value for 'genre'.");
        assertBadRequest("/api/events?from=8-1-2030", "Invalid value for 'from'.");
        assertBadRequest("/api/events?from=2030-01-10&to=2030-01-09", "The date range ends before it starts.");
        assertBadRequest("/api/events?page=-1", "Invalid value for 'page'.");
        assertBadRequest("/api/events?size=0", "Invalid value for 'size'.");
        assertBadRequest("/api/events?size=51", "Invalid value for 'size'.");
        assertThat(api.get("/api/events?size=50").status()).isEqualTo(200);
    }

    // --- helpers -------------------------------------------------------------------------------

    /** {@code GET /api/events} with these query parameters, given as name, value, name, value... */
    private JsonNode search(String... parameters) {
        StringBuilder query = new StringBuilder();
        for (int i = 0; i < parameters.length; i += 2) {
            query.append(i == 0 ? "?" : "&").append(parameters[i]).append('=')
                    .append(URLEncoder.encode(parameters[i + 1], StandardCharsets.UTF_8));
        }
        ApiResponse response = api.get("/api/events" + query);
        assertThat(response.status()).as("GET /api/events" + query).isEqualTo(200);
        return response.body();
    }

    private static List<String> names(JsonNode page) {
        return page.get("items").valueStream().map(event -> event.get("name").asString()).toList();
    }

    /** Each listed Event's name with the Venues of its listed Shows, in order. */
    private static Map<String, List<String>> venues(JsonNode page) {
        return page.get("items").valueStream().collect(Collectors.toMap(
                event -> event.get("name").asString(),
                event -> event.get("shows").valueStream().map(show -> show.get("venue").get("name").asString()).toList(),
                (a, b) -> a, LinkedHashMap::new));
    }

    private static JsonNode event(JsonNode page, String name) {
        return page.get("items").valueStream().filter(event -> event.get("name").asString().equals(name))
                .findFirst().orElseThrow();
    }

    private void assertBadRequest(String path, String message) {
        ApiResponse response = api.get(path);
        assertThat(response.status()).as(path).isEqualTo(400);
        assertThat(response.body().get("message").asString()).as(path).isEqualTo(message);
    }

    private long eventId(String name) {
        return jdbc.sql("select id from event where name = ?").param(name).query(Long.class).single();
    }

    private long venueId(String name) {
        return jdbc.sql("select id from venue where name = ?").param(name).query(Long.class).single();
    }
}

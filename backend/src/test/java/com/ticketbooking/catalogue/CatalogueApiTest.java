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
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.Responses;
import com.ticketbooking.support.TestCustomers;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** The public catalogue over HTTP: no sign-in, seed data as agreed in ADR 0001. Search is in {@link CatalogueSearchTest}. */
@IntegrationTest
class CatalogueApiTest {

    @Autowired
    ApiClient api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    TestCustomers customers;

    @Test
    void an_anonymous_visitor_lists_the_published_events_with_their_details_shows_venues_times_and_prices() {
        ApiResponse response = api.get("/api/events");

        assertThat(response.status()).isEqualTo(200);
        JsonNode page = response.body();
        assertThat(page.get("page").asInt()).isZero();
        assertThat(page.get("size").asInt()).isEqualTo(10);
        assertThat(page.get("totalItems").asInt()).isEqualTo(5);
        assertThat(page.get("totalPages").asInt()).isEqualTo(1);
        JsonNode events = page.get("items");
        assertThat(events.valueStream().map(event -> event.get("name").asString()))
                .as("by their first Show, without the Draft Event")
                .containsExactly(OTHER, EVENT_1, SPORTS, EVENT_2, CONFERENCE);

        JsonNode event1 = events.get(1);
        assertThat(event1.get("genre").asString()).isEqualTo("CONCERT");
        assertThat(event1.get("description").asString()).startsWith("A string quartet and piano");
        assertThat(event1.get("imageUrl").asString()).isEqualTo("/seed/events/autumn-concert.svg");
        assertThat(event1.get("shows").size()).isEqualTo(2);
        // The Clock starts at 2030-01-01T09:00Z (16:00 in Vietnam); Shows are seeded days later.
        assertShow(event1.get("shows").get(0), VENUE_A, HA_NOI, "2030-01-08T12:30:00Z", "2030-01-08T15:00:00Z", 150_000, 250_000);
        assertShow(event1.get("shows").get(1), VENUE_B, HO_CHI_MINH_CITY, "2030-01-09T12:30:00Z", "2030-01-09T15:00:00Z", 180_000, 300_000);
        assertThat(event1.get("shows").get(0).get("venue").get("address").asString()).isEqualTo("18 Lý Thái Tổ, Hoàn Kiếm");

        JsonNode event2 = events.get(3);
        assertThat(event2.get("genre").asString()).isEqualTo("THEATRE");
        assertShow(event2.get("shows").get(0), VENUE_A, HA_NOI, "2030-01-15T13:00:00Z", "2030-01-15T15:30:00Z", 200_000, 350_000);
        assertShow(event2.get("shows").get(1), VENUE_B, HO_CHI_MINH_CITY, "2030-01-16T13:00:00Z", "2030-01-16T15:30:00Z", 220_000, 400_000);

        assertThat(events.get(0).get("imageUrl").isNull()).as("the Event without an image").isTrue();

        List<Long> showIds = jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id
                        where e.name in (?, ?) order by s.starts_at""")
                .params(EVENT_1, EVENT_2).query(Long.class).list();
        assertThat(List.of(
                event1.get("shows").get(0).get("id").asLong(), event1.get("shows").get(1).get("id").asLong(),
                event2.get("shows").get(0).get("id").asLong(), event2.get("shows").get(1).get("id").asLong()))
                .isEqualTo(showIds);
    }

    @Test
    void the_seat_map_shows_every_show_seat_with_its_category_price_and_availability() {
        long show = showId(EVENT_1, VENUE_A);

        ApiResponse response = api.get("/api/shows/" + show);

        assertThat(response.status()).isEqualTo(200);
        JsonNode body = response.body();
        assertThat(body.get("event").get("name").asString()).isEqualTo(EVENT_1);
        assertThat(body.get("venue").get("name").asString()).isEqualTo(VENUE_A);
        assertThat(body.get("venue").get("city").asString()).isEqualTo(HA_NOI);
        assertThat(body.get("startsAt").asString()).isEqualTo("2030-01-08T12:30:00Z");
        assertThat(body.get("prices").get("standard").asLong()).isEqualTo(150_000);
        assertThat(body.get("prices").get("premium").asLong()).isEqualTo(250_000);

        JsonNode seats = body.get("seats");
        assertThat(seats.size()).isEqualTo(40);
        assertSeat(seats.get(0), "A1", "A", 1, "PREMIUM", 250_000);
        assertSeat(seats.get(15), "B8", "B", 8, "PREMIUM", 250_000);
        assertSeat(seats.get(16), "C1", "C", 1, "STANDARD", 150_000);
        assertSeat(seats.get(39), "E8", "E", 8, "STANDARD", 150_000);
        for (JsonNode seat : seats) {
            assertThat(seat.get("available").asBoolean()).as(seat.get("label").asString()).isTrue();
        }

        List<Long> showSeatIds = jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? order by st.row_label, st.seat_number""")
                .param(show).query(Long.class).list();
        List<Long> served = new ArrayList<>();
        seats.forEach(seat -> served.add(seat.get("id").asLong()));
        assertThat(served).as("seat ids are ShowSeat ids of this Show").isEqualTo(showSeatIds);
    }

    @Test
    void held_pending_and_sold_show_seats_are_unavailable_without_revealing_who_holds_them() {
        long show = showId(EVENT_1, VENUE_A);
        Instant now = clock.instant();
        long holder = customers.create("holder@example.test");
        long buyer = customers.create("buyer@example.test");
        long late = customers.create("late@example.test");
        long other = customers.create("other@example.test");
        insertHold(holder, show, "ACTIVE", now.plusSeconds(300), "A1", "A2");
        insertHold(late, show, "ACTIVE", now, "A3");
        insertHold(other, show, "CANCELLED", now.plusSeconds(300), "A4");
        long pendingHold = insertHold(buyer, show, "ACTIVE", now.plusSeconds(300), "A5");
        insertOrder(buyer, pendingHold, "PENDING", now.plusSeconds(300), show, "A5");
        long cancelledHold = insertHold(other, show, "ACTIVE", now.plusSeconds(300), "A6");
        insertOrder(other, cancelledHold, "CANCELLED", now.plusSeconds(300), show, "A6");
        jdbc.sql("update show_seat set status = 'SOLD' where id = ?").param(showSeatId(show, "A7")).update();

        ApiResponse response = api.get("/api/shows/" + show);

        assertThat(response.status()).isEqualTo(200);
        Map<String, Boolean> availability = new LinkedHashMap<>();
        response.body().get("seats").forEach(seat -> {
            availability.put(seat.get("label").asString(), seat.get("available").asBoolean());
            assertThat(seat.propertyNames()).containsExactlyInAnyOrder(
                    "id", "label", "row", "number", "category", "price", "available");
        });
        assertThat(availability).containsEntry("A1", false).containsEntry("A2", false)
                .as("a Hold at its deadline has expired").containsEntry("A3", true)
                .as("a cancelled Hold").containsEntry("A4", true)
                .as("a Pending Order").containsEntry("A5", false)
                .as("a Cancelled Order").containsEntry("A6", true)
                .as("Sold").containsEntry("A7", false)
                .containsEntry("A8", true);
        assertThat(availability.values().stream().filter(available -> !available)).hasSize(4);
        assertThat(jdbc.sql("""
                        select count(*) from hold_show_seat hs join show_seat ss on ss.id = hs.show_seat_id
                        where ss.show_id = ?""").param(show).query(Long.class).single())
                .as("browsing reserves and releases nothing").isEqualTo(6);
        assertThat(jdbc.sql("select count(*) from show_seat where status = 'SOLD'").query(Long.class).single())
                .isEqualTo(1);

        String text = response.body().toString();
        assertThat(text).doesNotContain("example.test", "holder", "buyer", "customer", "deadline", "hold", "SOLD");

        clock.set(now.plusSeconds(300));
        assertThat(api.get("/api/shows/" + show).body().get("seats").get(0).get("available").asBoolean())
                .as("A1 is available the instant its Hold reaches its deadline, without cleanup").isTrue();
    }

    @Test
    void an_unknown_show_is_not_found() {
        long unknown = jdbc.sql("select max(id) + 1 from show").query(Long.class).single();

        assertThat(api.get("/api/shows/" + unknown).status()).isEqualTo(404);
    }

    @Test
    void a_draft_events_show_is_not_found_exactly_like_a_show_that_does_not_exist() {
        long draft = showId(DRAFT, VENUE_B);
        long unknown = jdbc.sql("select max(id) + 1 from show").query(Long.class).single();

        ApiResponse response = api.get("/api/shows/" + draft);

        assertThat(response.status()).isEqualTo(404);
        Responses.assertIndistinguishable(response, api.get("/api/shows/" + unknown), "a Draft Event's Show");
    }

    @Test
    void the_catalogue_endpoints_are_documented_in_openapi() {
        JsonNode paths = api.get("/api/docs").body().get("paths");

        assertThat(paths.has("/api/events")).isTrue();
        assertThat(paths.has("/api/events/{eventId}")).isTrue();
        assertThat(paths.has("/api/cities")).isTrue();
        assertThat(paths.has("/api/shows/{showId}")).isTrue();
    }

    private long showId(String event, String venue) {
        return jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(event, venue).query(Long.class).single();
    }

    private long insertHold(long customer, long show, String status, Instant deadline, String... labels) {
        long hold = jdbc.sql("""
                        insert into hold (customer_id, show_id, status, deadline, created_at, request_id)
                        values (?, ?, ?, ?, ?, gen_random_uuid()) returning id""")
                .params(customer, show, status, Timestamp.from(deadline), Timestamp.from(clock.instant()))
                .query(Long.class).single();
        for (String label : labels) {
            jdbc.sql("insert into hold_show_seat (hold_id, show_seat_id) values (?, ?)")
                    .params(hold, showSeatId(show, label)).update();
        }
        return hold;
    }

    private void insertOrder(long customer, long hold, String status, Instant deadline, long show, String label) {
        long order = jdbc.sql("""
                        insert into customer_order (customer_id, hold_id, status, total, deadline, created_at)
                        values (?, ?, ?, 250000, ?, ?) returning id""")
                .params(customer, hold, status, Timestamp.from(deadline), Timestamp.from(clock.instant()))
                .query(Long.class).single();
        jdbc.sql("insert into order_show_seat (order_id, show_seat_id, price) values (?, ?, 250000)")
                .params(order, showSeatId(show, label)).update();
    }

    private long showSeatId(long show, String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.label = ?""")
                .params(show, label).query(Long.class).single();
    }

    private static void assertSeat(JsonNode seat, String label, String row, int number, String category, long price) {
        assertThat(seat.get("label").asString()).isEqualTo(label);
        assertThat(seat.get("row").asString()).isEqualTo(row);
        assertThat(seat.get("number").asInt()).isEqualTo(number);
        assertThat(seat.get("category").asString()).isEqualTo(category);
        assertThat(seat.get("price").asLong()).isEqualTo(price);
    }

    private static void assertShow(JsonNode show, String venue, String city, String startsAt, String endsAt,
                                   long standard, long premium) {
        assertThat(show.get("venue").get("name").asString()).isEqualTo(venue);
        assertThat(show.get("venue").get("city").asString()).isEqualTo(city);
        assertThat(show.get("venue").get("timeZone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(show.get("startsAt").asString()).isEqualTo(startsAt);
        assertThat(show.get("endsAt").asString()).isEqualTo(endsAt);
        assertThat(show.get("prices").get("currency").asString()).isEqualTo("VND");
        assertThat(show.get("prices").get("standard").asLong()).isEqualTo(standard);
        assertThat(show.get("prices").get("premium").asLong()).isEqualTo(premium);
    }
}

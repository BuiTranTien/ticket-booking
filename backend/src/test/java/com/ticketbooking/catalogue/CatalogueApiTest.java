package com.ticketbooking.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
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

/** The public catalogue over HTTP: no sign-in, seed data as agreed in ADR 0001. */
@IntegrationTest
class CatalogueApiTest {

    @Autowired
    ApiClient api;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Test
    void an_anonymous_visitor_lists_both_events_with_their_shows_venues_times_and_prices() {
        ApiResponse response = api.get("/api/events");

        assertThat(response.status()).isEqualTo(200);
        JsonNode events = response.body();
        assertThat(events.size()).isEqualTo(2);

        JsonNode event1 = events.get(0);
        assertThat(event1.get("name").asString()).isEqualTo("Event 1");
        assertThat(event1.get("shows").size()).isEqualTo(2);
        // The Clock starts at 2030-01-01T09:00Z (16:00 in Vietnam); Shows are seeded days later.
        assertShow(event1.get("shows").get(0), "Venue A", "2030-01-08T12:30:00Z", "2030-01-08T15:00:00Z", 150_000, 250_000);
        assertShow(event1.get("shows").get(1), "Venue B", "2030-01-09T12:30:00Z", "2030-01-09T15:00:00Z", 180_000, 300_000);

        JsonNode event2 = events.get(1);
        assertThat(event2.get("name").asString()).isEqualTo("Event 2");
        assertShow(event2.get("shows").get(0), "Venue A", "2030-01-15T13:00:00Z", "2030-01-15T15:30:00Z", 200_000, 350_000);
        assertShow(event2.get("shows").get(1), "Venue B", "2030-01-16T13:00:00Z", "2030-01-16T15:30:00Z", 220_000, 400_000);

        List<Long> showIds = jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id order by e.name, s.starts_at""")
                .query(Long.class).list();
        assertThat(List.of(
                event1.get("shows").get(0).get("id").asLong(), event1.get("shows").get(1).get("id").asLong(),
                event2.get("shows").get(0).get("id").asLong(), event2.get("shows").get(1).get("id").asLong()))
                .isEqualTo(showIds);
    }

    @Test
    void the_seat_map_shows_every_show_seat_with_its_category_price_and_availability() {
        long show = showId("Event 1", "Venue A");

        ApiResponse response = api.get("/api/shows/" + show);

        assertThat(response.status()).isEqualTo(200);
        JsonNode body = response.body();
        assertThat(body.get("event").get("name").asString()).isEqualTo("Event 1");
        assertThat(body.get("venue").get("name").asString()).isEqualTo("Venue A");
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
        long show = showId("Event 1", "Venue A");
        Instant now = clock.instant();
        long holder = insertCustomer("holder@example.test");
        long buyer = insertCustomer("buyer@example.test");
        long late = insertCustomer("late@example.test");
        long other = insertCustomer("other@example.test");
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
    void the_catalogue_endpoints_are_documented_in_openapi() {
        JsonNode paths = api.get("/api/docs").body().get("paths");

        assertThat(paths.has("/api/events")).isTrue();
        assertThat(paths.has("/api/shows/{showId}")).isTrue();
    }

    private long showId(String event, String venue) {
        return jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(event, venue).query(Long.class).single();
    }

    private long insertCustomer(String email) {
        return jdbc.sql("insert into customer (email) values (?) returning id").param(email).query(Long.class).single();
    }

    private long insertHold(long customer, long show, String status, Instant deadline, String... labels) {
        long hold = jdbc.sql("""
                        insert into hold (customer_id, show_id, status, deadline, created_at)
                        values (?, ?, ?, ?, ?) returning id""")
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

    private static void assertShow(JsonNode show, String venue, String startsAt, String endsAt, long standard, long premium) {
        assertThat(show.get("venue").get("name").asString()).isEqualTo(venue);
        assertThat(show.get("venue").get("timeZone").asString()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(show.get("startsAt").asString()).isEqualTo(startsAt);
        assertThat(show.get("endsAt").asString()).isEqualTo(endsAt);
        assertThat(show.get("prices").get("currency").asString()).isEqualTo("VND");
        assertThat(show.get("prices").get("standard").asLong()).isEqualTo(standard);
        assertThat(show.get("prices").get("premium").asLong()).isEqualTo(premium);
    }
}

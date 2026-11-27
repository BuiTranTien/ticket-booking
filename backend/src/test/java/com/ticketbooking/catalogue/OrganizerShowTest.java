package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.Responses;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Scheduling Shows (ADR 0001, ADR 0007): creating a Show creates one ShowSeat per Seat of its Venue
 * at the category prices; Shows at one Venue never overlap and start in the future; a Show may be
 * changed or removed until its first Hold and never from then on.
 */
@IntegrationTest
class OrganizerShowTest {

    @Autowired
    TestCustomers accounts;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    BrowserSession organizer;
    long event;
    long venueA;
    long venueB;

    @BeforeEach
    void startWithADraftEvent() {
        freshDatabase.reset();
        organizer = accounts.signIn(ORGANIZER_1);
        event = organizer.post("/api/organizer/events", Map.of("name", "Late-night recital")).body().get("id").asLong();
        venueA = venue(VENUE_A);
        venueB = venue(VENUE_B);
    }

    @Test
    void creating_a_show_creates_a_show_seat_for_every_seat_at_the_category_prices() {
        // The Clock starts at 2030-01-01 16:00 in the Venues' time zone.
        ApiResponse created = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA, "2030-02-01T19:30", "2030-02-01T21:30", 120_000, 240_000));

        assertThat(created.status()).isEqualTo(201);
        JsonNode show = created.body().get("shows").get(0);
        long id = show.get("id").asLong();
        assertThat(created.headers().firstValue("Location")).hasValue("/api/organizer/shows/" + id);
        assertThat(show.get("startsAt").asString()).as("local to the Venue, UTC+7").isEqualTo("2030-02-01T12:30:00Z");
        assertThat(show.get("endsAt").asString()).isEqualTo("2030-02-01T14:30:00Z");
        assertThat(show.get("localStartsAt").asString()).isEqualTo("2030-02-01T19:30:00");
        assertThat(show.get("changeable").asBoolean()).isTrue();
        assertThat(show.get("capacity").asInt()).isEqualTo(40);

        // Venue A: 5 rows of 8, the first two rows Premium.
        assertThat(jdbc.sql("""
                        select st.category || ' ' || ss.price || ' ' || ss.status
                        from show_seat ss join seat st on st.id = ss.seat_id where ss.show_id = ?
                        group by st.category, ss.price, ss.status order by 1""")
                .param(id).query(String.class).list())
                .containsExactly("PREMIUM 240000 AVAILABLE", "STANDARD 120000 AVAILABLE");
        assertThat(jdbc.sql("select count(*) from show_seat where show_id = ?").param(id).query(Integer.class).single())
                .isEqualTo(40);
        assertThat(jdbc.sql("""
                        select count(*) from seat st where st.venue_id = ?
                          and not exists (select 1 from show_seat ss where ss.show_id = ? and ss.seat_id = st.id)""")
                .params(venueA, id).query(Integer.class).single()).as("every Seat has its ShowSeat").isZero();
    }

    @Test
    void the_organizer_previews_a_draft_events_show_with_its_seat_map() {
        long show = createShow(venueB, "2030-02-01T19:30", "2030-02-01T21:30");

        ApiResponse preview = organizer.get("/api/organizer/shows/" + show);

        assertThat(preview.status()).isEqualTo(200);
        assertThat(preview.body().get("seats").size()).isEqualTo(60);
        assertThat(preview.body().get("event").get("name").asString()).isEqualTo("Late-night recital");
        assertThat(accounts.signIn(CUSTOMER_1).get("/api/shows/" + show).status())
                .as("the public sees no Draft Event's Show").isEqualTo(404);
    }

    @Test
    void a_show_overlapping_another_at_the_same_venue_is_rejected() {
        createShow(venueA, "2030-02-01T19:00", "2030-02-01T21:00");

        ApiResponse overlapping = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA, "2030-02-01T20:59", "2030-02-01T23:00", 1000, 2000));
        ApiResponse otherVenue = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueB, "2030-02-01T20:00", "2030-02-01T22:00", 1000, 2000));
        ApiResponse rightAfter = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA, "2030-02-01T21:00", "2030-02-01T22:00", 1000, 2000));

        assertThat(overlapping.status()).isEqualTo(409);
        assertThat(overlapping.body().get("message").asString()).isEqualTo("Another Show at this Venue overlaps these times.");
        assertThat(otherVenue.status()).as("another Venue is free").isEqualTo(201);
        assertThat(rightAfter.status()).as("a Show may start when another ends").isEqualTo(201);
        assertThat(showCount()).isEqualTo(3);
    }

    @Test
    void a_show_must_start_in_the_future_and_end_after_it_starts() {
        ApiResponse past = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA, "2030-01-01T15:00", "2030-01-01T17:00", 1000, 2000));
        ApiResponse backwards = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA, "2030-02-01T21:00", "2030-02-01T21:00", 1000, 2000));
        ApiResponse unknownVenue = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA + venueB + 1000, "2030-02-01T19:00", "2030-02-01T21:00", 1000, 2000));
        ApiResponse free = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venueA, "2030-02-01T19:00", "2030-02-01T21:00", 0, 2000));

        assertThat(Responses.fieldsWithErrors(past)).containsExactly("startsAt");
        assertThat(Responses.fieldsWithErrors(backwards)).containsExactly("endsAt");
        assertThat(Responses.fieldsWithErrors(unknownVenue)).containsExactly("venueId");
        assertThat(Responses.fieldsWithErrors(free)).containsExactly("standardPrice");
        assertThat(showCount()).isZero();
    }

    @Test
    void a_show_can_be_changed_before_its_first_hold() {
        long show = createShow(venueA, "2030-02-01T19:00", "2030-02-01T21:00");

        ApiResponse samePlace = organizer.send("PUT", "/api/organizer/shows/" + show,
                show(venueA, "2030-02-02T18:00", "2030-02-02T20:00", 130_000, 260_000));
        assertThat(samePlace.status()).isEqualTo(200);
        assertThat(seatPrices(show)).containsExactly("PREMIUM 260000", "STANDARD 130000");

        ApiResponse moved = organizer.send("PUT", "/api/organizer/shows/" + show,
                show(venueB, "2030-02-02T18:00", "2030-02-02T20:00", 140_000, 280_000));
        assertThat(moved.status()).isEqualTo(200);
        JsonNode changed = moved.body().get("shows").get(0);
        assertThat(changed.get("venue").get("name").asString()).isEqualTo(VENUE_B);
        assertThat(changed.get("localStartsAt").asString()).isEqualTo("2030-02-02T18:00:00");
        assertThat(changed.get("capacity").asInt()).as("Venue B's 60 Seats").isEqualTo(60);
        assertThat(seatPrices(show)).containsExactly("PREMIUM 280000", "STANDARD 140000");
        assertThat(jdbc.sql("""
                        select count(*) from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.venue_id = ?""")
                .params(show, venueB).query(Integer.class).single()).isEqualTo(60);
    }

    @Test
    void a_show_can_be_removed_before_its_first_hold() {
        long show = createShow(venueA, "2030-02-01T19:00", "2030-02-01T21:00");

        ApiResponse removed = organizer.send("DELETE", "/api/organizer/shows/" + show, null);

        assertThat(removed.status()).isEqualTo(200);
        assertThat(removed.body().get("shows").isEmpty()).isTrue();
        assertThat(showCount()).isZero();
        assertThat(jdbc.sql("select count(*) from show_seat where show_id = ?").param(show).query(Integer.class).single())
                .isZero();
    }

    @Test
    void a_show_is_fixed_from_its_first_hold_even_after_that_hold_is_cancelled_or_expired() {
        long show = createShow(venueA, "2030-02-01T19:00", "2030-02-01T21:00");
        publish();
        BrowserSession customer = accounts.signIn(CUSTOMER_1);
        JsonNode hold = Bookings.hold(customer, seats(show, 1));
        customer.post("/api/holds/" + hold.get("id").asLong() + "/cancel", Map.of("revision", 1));

        assertFixed(show, "after its Hold was cancelled");

        JsonNode second = Bookings.hold(customer, seats(show, 1));
        clock.advance(Duration.ofMinutes(5));
        assertThat(customer.get("/api/holds/" + second.get("id").asLong()).body().get("status").asString())
                .isEqualTo("EXPIRED");

        assertFixed(show, "after its Hold expired");
        assertThat(organizer.get("/api/organizer/events/" + event).body().get("shows").get(0).get("changeable")
                .asBoolean()).isFalse();
    }

    @Test
    void a_show_a_hold_moved_away_from_stays_fixed() {
        long first = createShow(venueA, "2030-02-01T19:00", "2030-02-01T21:00");
        long second = createShow(venueB, "2030-02-01T19:00", "2030-02-01T21:00");
        publish();
        BrowserSession customer = accounts.signIn(CUSTOMER_1);
        JsonNode hold = Bookings.hold(customer, seats(first, 1));
        ApiResponse moved = customer.post("/api/holds/" + hold.get("id").asLong() + "/replace",
                Map.of("revision", 1, "showSeatIds", seats(second, 1)));
        assertThat(moved.status()).isEqualTo(200);

        assertFixed(first, "after its Hold moved to another Show");
        assertFixed(second, "once a Hold moved to it");
    }

    private void assertFixed(long show, String when) {
        String before = String.join(",", seatPrices(show));
        ApiResponse change = organizer.send("PUT", "/api/organizer/shows/" + show,
                show(venueA, "2030-02-03T19:00", "2030-02-03T21:00", 999, 9999));
        ApiResponse removal = organizer.send("DELETE", "/api/organizer/shows/" + show, null);

        assertThat(change.status()).as("changing %s", when).isEqualTo(409);
        assertThat(change.body().get("message").asString())
                .isEqualTo("The Show has been held, so it can no longer be changed or removed.");
        assertThat(removal.status()).as("removing %s", when).isEqualTo(409);
        assertThat(String.join(",", seatPrices(show))).isEqualTo(before);
    }

    private void publish() {
        organizer.send("PUT", "/api/organizer/events/" + event,
                Map.of("name", "Late-night recital", "description", "Piano after dark.", "genre", "CONCERT"));
        assertThat(organizer.post("/api/organizer/events/" + event + "/publish", null).status()).isEqualTo(200);
    }

    private long createShow(long venue, String startsAt, String endsAt) {
        ApiResponse created = organizer.post("/api/organizer/events/" + event + "/shows",
                show(venue, startsAt, endsAt, 100_000, 200_000));
        assertThat(created.status()).as("creating a Show").isEqualTo(201);
        String location = created.headers().firstValue("Location").orElseThrow();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private static Map<String, Object> show(long venue, String startsAt, String endsAt, long standard, long premium) {
        return Map.of("venueId", venue, "startsAt", startsAt, "endsAt", endsAt, "standardPrice", standard,
                "premiumPrice", premium);
    }

    private List<Long> seats(long show, int count) {
        return jdbc.sql("select id from show_seat where show_id = ? order by id limit ?").params(show, count)
                .query(Long.class).list();
    }

    private List<String> seatPrices(long show) {
        return jdbc.sql("""
                        select distinct st.category || ' ' || ss.price
                        from show_seat ss join seat st on st.id = ss.seat_id where ss.show_id = ? order by 1""")
                .param(show).query(String.class).list();
    }

    private long showCount() {
        return jdbc.sql("select count(*) from show where event_id = ?").param(event).query(Long.class).single();
    }

    private long venue(String name) {
        return jdbc.sql("select id from venue where name = ?").param(name).query(Long.class).single();
    }
}

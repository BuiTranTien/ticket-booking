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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketbooking.seed.SeedRunner;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.SqlInvariants;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Case D-01: the runtime seed matches ADR 0001 exactly, including its note on the catalogue grown
 * for search: every Genre across two cities, one Draft Event.
 */
@IntegrationTest
class CatalogueSeedTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    Flyway flyway;

    @Autowired
    SeedRunner seedRunner;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    SqlInvariants invariants;

    @AfterEach
    void restoreFreshData() {
        freshDatabase.reset();
    }

    @Test
    void seeds_six_events_nine_shows_and_four_hundred_sixty_initially_available_show_seats() {
        assertThat(count("event")).isEqualTo(6);
        assertThat(count("show")).isEqualTo(9);
        assertThat(count("seat")).isEqualTo(100);
        assertThat(count("show_seat")).isEqualTo(460);
        assertThat(jdbc.sql("select count(*) from show_seat where status <> 'AVAILABLE'").query(Long.class).single())
                .isZero();
        assertThat(count("hold") + count("customer_order") + count("ticket")).isZero();
        invariants.assertSatisfied();
    }

    @Test
    void the_events_cover_every_genre_and_one_of_them_is_draft() {
        List<String> events = jdbc.sql("select name || ' / ' || genre || ' / ' || status from event order by id")
                .query(String.class).list();

        assertThat(events).containsExactly(
                EVENT_1 + " / CONCERT / PUBLISHED",
                EVENT_2 + " / THEATRE / PUBLISHED",
                SPORTS + " / SPORTS / PUBLISHED",
                CONFERENCE + " / CONFERENCE / PUBLISHED",
                OTHER + " / OTHER / PUBLISHED",
                DRAFT + " / CONCERT / DRAFT");
        assertThat(jdbc.sql("select count(*) from event where description = ''").query(Long.class).single())
                .as("every Event has a description").isZero();
        assertThat(jdbc.sql("select name from event where image_url is null").query(String.class).list())
                .as("seeded images ship with the frontend; one Event shows the placeholder").containsExactly(OTHER);
        assertThat(jdbc.sql("select image_url from event where image_url is not null").query(String.class).list())
                .hasSize(5)
                .allSatisfy(url -> assertThat(url).startsWith("/seed/events/").endsWith(".svg"));
    }

    @Test
    void the_venues_are_in_ha_noi_and_ho_chi_minh_city() {
        List<String> venues = jdbc.sql("select name || ' / ' || city || ' / ' || time_zone from venue order by id")
                .query(String.class).list();

        assertThat(venues).containsExactly(
                VENUE_A + " / " + HA_NOI + " / Asia/Ho_Chi_Minh",
                VENUE_B + " / " + HO_CHI_MINH_CITY + " / Asia/Ho_Chi_Minh");
        assertThat(jdbc.sql("select count(*) from venue where address = ''").query(Long.class).single())
                .as("every Venue has a street address").isZero();
    }

    @Test
    void the_database_allows_only_the_five_genres_and_draft_or_published() {
        assertThatThrownBy(() -> jdbc.sql("""
                        insert into event (organizer_id, name, description, genre, status)
                        values ((select min(id) from account where role = 'ORGANIZER'), 'x', 'x', 'FESTIVAL', 'DRAFT')""").update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("event_genre_check");
        assertThatThrownBy(() -> jdbc.sql("""
                        insert into event (organizer_id, name, description, genre, status)
                        values ((select min(id) from account where role = 'ORGANIZER'), 'x', 'x', 'OTHER', 'CANCELLED')""").update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("event_status_check");
    }

    @Test
    void event_1_belongs_to_the_first_organizer_and_event_2_to_the_second() {
        List<String> owners = jdbc.sql("""
                        select e.name || ' by ' || a.email from event e join account a on a.id = e.organizer_id
                        where a.role = 'ORGANIZER' order by e.id""")
                .query(String.class).list();

        assertThat(owners).containsExactly(
                EVENT_1 + " by organizer1@example.com", EVENT_2 + " by organizer2@example.com",
                SPORTS + " by organizer1@example.com", CONFERENCE + " by organizer2@example.com",
                OTHER + " by organizer1@example.com", DRAFT + " by organizer2@example.com");
    }

    @Test
    void each_show_takes_a_slot_at_venue_a_in_ha_noi_or_venue_b_in_ho_chi_minh_city() {
        List<String> shows = jdbc.sql("""
                        select e.name || ' @ ' || v.name from show s
                        join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        order by e.id, v.id""")
                .query(String.class).list();

        assertThat(shows).containsExactly(
                EVENT_1 + " @ " + VENUE_A, EVENT_1 + " @ " + VENUE_B,
                EVENT_2 + " @ " + VENUE_A, EVENT_2 + " @ " + VENUE_B,
                SPORTS + " @ " + VENUE_B,
                CONFERENCE + " @ " + VENUE_A, CONFERENCE + " @ " + VENUE_B,
                OTHER + " @ " + VENUE_A,
                DRAFT + " @ " + VENUE_B);
    }

    @Test
    void event_1_and_event_2_keep_their_agreed_schedule() {
        // The Clock starts at 2030-01-01T09:00Z, 16:00 on 1 January in Vietnam.
        assertThat(schedule(EVENT_1)).containsExactly(
                "2030-01-08T12:30:00Z-2030-01-08T15:00:00Z @ " + VENUE_A,
                "2030-01-09T12:30:00Z-2030-01-09T15:00:00Z @ " + VENUE_B);
        assertThat(schedule(EVENT_2)).containsExactly(
                "2030-01-15T13:00:00Z-2030-01-15T15:30:00Z @ " + VENUE_A,
                "2030-01-16T13:00:00Z-2030-01-16T15:30:00Z @ " + VENUE_B);
    }

    @Test
    void venue_a_has_five_rows_of_eight_and_venue_b_six_rows_of_ten_with_the_first_two_rows_premium() {
        assertThat(seatLabels(VENUE_A, "PREMIUM")).containsExactly(
                "A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8",
                "B1", "B2", "B3", "B4", "B5", "B6", "B7", "B8");
        assertThat(seatLabels(VENUE_A, "STANDARD")).hasSize(24)
                .startsWith("C1").endsWith("E8").doesNotContain("F1", "A9", "C9");
        assertThat(seatLabels(VENUE_B, "PREMIUM")).hasSize(20)
                .startsWith("A1").contains("A10", "B10").endsWith("B10");
        assertThat(seatLabels(VENUE_B, "STANDARD")).hasSize(40)
                .startsWith("C1").contains("F10").endsWith("F10").doesNotContain("G1", "C11");
    }

    @Test
    void every_show_seat_carries_its_shows_category_price_in_whole_dong() {
        Map<String, Map<String, Long>> prices = new TreeMap<>();
        jdbc.sql("""
                        select e.name || ' @ ' || v.name as show, st.category, min(ss.price) as low, max(ss.price) as high,
                               count(*) as seats
                        from show_seat ss
                        join show s on s.id = ss.show_id join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id join seat st on st.id = ss.seat_id
                        group by 1, 2""")
                .query((rs, row) -> {
                    assertThat(rs.getLong("low")).as("one price per category").isEqualTo(rs.getLong("high"));
                    prices.computeIfAbsent(rs.getString("show"), show -> new TreeMap<>())
                            .put(rs.getString("category") + " x" + rs.getLong("seats"), rs.getLong("low"));
                    return null;
                })
                .list();

        assertThat(prices).hasSize(9).containsAllEntriesOf(Map.of(
                EVENT_1 + " @ " + VENUE_A, Map.of("PREMIUM x16", 250_000L, "STANDARD x24", 150_000L),
                EVENT_1 + " @ " + VENUE_B, Map.of("PREMIUM x20", 300_000L, "STANDARD x40", 180_000L),
                EVENT_2 + " @ " + VENUE_A, Map.of("PREMIUM x16", 350_000L, "STANDARD x24", 200_000L),
                EVENT_2 + " @ " + VENUE_B, Map.of("PREMIUM x20", 400_000L, "STANDARD x40", 220_000L)));
    }

    @Test
    void every_show_seat_belongs_to_a_seat_of_its_shows_venue() {
        assertThat(jdbc.sql("""
                        select count(*) from show_seat ss
                        join show s on s.id = ss.show_id join seat st on st.id = ss.seat_id
                        where st.venue_id <> s.venue_id""")
                .query(Long.class).single()).isZero();
    }

    @Test
    void show_start_times_are_in_the_future_and_shows_at_one_venue_never_overlap() {
        Instant seededAt = clock.instant();

        assertThat(jdbc.sql("select count(*) from show where starts_at <= ? or ends_at <= starts_at")
                .param(Timestamp.from(seededAt)).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("""
                        select count(*) from show a join show b
                          on a.venue_id = b.venue_id and a.id < b.id
                         and a.starts_at < b.ends_at and b.starts_at < a.ends_at""")
                .query(Long.class).single()).isZero();
    }

    @Test
    void show_start_times_are_offsets_from_first_startup() {
        List<Instant> seededInJanuary = startTimes();
        Instant later = MutableClock.DEFAULT_INSTANT.plusSeconds(90L * 24 * 3600);

        clock.set(later);
        flyway.clean();
        flyway.migrate();
        seedRunner.seedIfEmpty();

        List<Instant> seededInApril = startTimes();
        assertThat(seededInApril).hasSize(9).allSatisfy(start -> assertThat(start).isAfter(later));
        for (int i = 0; i < 9; i++) {
            assertThat(seededInApril.get(i)).isEqualTo(seededInJanuary.get(i).plusSeconds(90L * 24 * 3600));
        }
    }

    @Test
    void restarting_keeps_the_seeded_shows_instead_of_seeding_again() {
        List<Instant> before = startTimes();
        clock.set(MutableClock.DEFAULT_INSTANT.plusSeconds(3600));

        seedRunner.seedIfEmpty();

        assertThat(count("show")).isEqualTo(9);
        assertThat(count("show_seat")).isEqualTo(460);
        assertThat(startTimes()).isEqualTo(before);
    }

    @Test
    void the_database_rejects_overlapping_shows_at_one_venue() {
        assertThatThrownBy(() -> jdbc.sql("""
                        insert into show (event_id, venue_id, starts_at, ends_at)
                        select event_id, venue_id, starts_at + interval '30 minutes', ends_at + interval '30 minutes'
                        from show order by starts_at limit 1""")
                .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("show_no_overlap_at_venue");
    }

    private long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    private List<String> seatLabels(String venue, String category) {
        return jdbc.sql("""
                        select st.label from seat st join venue v on v.id = st.venue_id
                        where v.name = ? and st.category = ?
                        order by st.row_label, st.seat_number""")
                .params(venue, category).query(String.class).list();
    }

    /** The Event's Shows in start order, each as "start-end @ Venue". */
    private List<String> schedule(String event) {
        return jdbc.sql("""
                        select s.starts_at, s.ends_at, v.name from show s
                        join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? order by s.starts_at""")
                .param(event)
                .query((rs, row) -> rs.getTimestamp("starts_at").toInstant() + "-"
                        + rs.getTimestamp("ends_at").toInstant() + " @ " + rs.getString("name"))
                .list();
    }

    private List<Instant> startTimes() {
        return jdbc.sql("select starts_at from show order by id")
                .query(Timestamp.class).list().stream().map(Timestamp::toInstant).toList();
    }
}

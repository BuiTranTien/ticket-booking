package com.ticketbooking.catalogue;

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

/** Case D-01: the runtime seed matches ADR 0001 exactly. */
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
    void seeds_two_events_four_shows_and_two_hundred_initially_available_show_seats() {
        assertThat(count("event")).isEqualTo(2);
        assertThat(count("show")).isEqualTo(4);
        assertThat(count("seat")).isEqualTo(100);
        assertThat(count("show_seat")).isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from show_seat where status <> 'AVAILABLE'").query(Long.class).single())
                .isZero();
        assertThat(count("hold") + count("customer_order") + count("ticket")).isZero();
        invariants.assertSatisfied();
    }

    @Test
    void each_event_has_one_show_at_venue_a_and_one_at_venue_b() {
        List<String> shows = jdbc.sql("""
                        select e.name || ' @ ' || v.name from show s
                        join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        order by e.name, v.name""")
                .query(String.class).list();

        assertThat(shows).containsExactly(
                "Event 1 @ Venue A", "Event 1 @ Venue B", "Event 2 @ Venue A", "Event 2 @ Venue B");
    }

    @Test
    void venue_a_has_five_rows_of_eight_and_venue_b_six_rows_of_ten_with_the_first_two_rows_premium() {
        assertThat(seatLabels("Venue A", "PREMIUM")).containsExactly(
                "A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8",
                "B1", "B2", "B3", "B4", "B5", "B6", "B7", "B8");
        assertThat(seatLabels("Venue A", "STANDARD")).hasSize(24)
                .startsWith("C1").endsWith("E8").doesNotContain("F1", "A9", "C9");
        assertThat(seatLabels("Venue B", "PREMIUM")).hasSize(20)
                .startsWith("A1").contains("A10", "B10").endsWith("B10");
        assertThat(seatLabels("Venue B", "STANDARD")).hasSize(40)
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

        assertThat(prices).isEqualTo(Map.of(
                "Event 1 @ Venue A", Map.of("PREMIUM x16", 250_000L, "STANDARD x24", 150_000L),
                "Event 1 @ Venue B", Map.of("PREMIUM x20", 300_000L, "STANDARD x40", 180_000L),
                "Event 2 @ Venue A", Map.of("PREMIUM x16", 350_000L, "STANDARD x24", 200_000L),
                "Event 2 @ Venue B", Map.of("PREMIUM x20", 400_000L, "STANDARD x40", 220_000L)));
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
        assertThat(seededInApril).hasSize(4).allSatisfy(start -> assertThat(start).isAfter(later));
        for (int i = 0; i < 4; i++) {
            assertThat(seededInApril.get(i)).isEqualTo(seededInJanuary.get(i).plusSeconds(90L * 24 * 3600));
        }
    }

    @Test
    void restarting_keeps_the_seeded_shows_instead_of_seeding_again() {
        List<Instant> before = startTimes();
        clock.set(MutableClock.DEFAULT_INSTANT.plusSeconds(3600));

        seedRunner.seedIfEmpty();

        assertThat(count("show")).isEqualTo(4);
        assertThat(count("show_seat")).isEqualTo(200);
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

    private List<Instant> startTimes() {
        return jdbc.sql("""
                        select s.starts_at from show s
                        join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        order by e.name, v.name""")
                .query(Timestamp.class).list().stream().map(Timestamp::toInstant).toList();
    }
}

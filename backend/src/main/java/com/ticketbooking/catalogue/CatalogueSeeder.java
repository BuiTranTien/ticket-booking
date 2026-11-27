package com.ticketbooking.catalogue;

import com.ticketbooking.seed.Seeder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The agreed demo catalogue (ADR 0001 and its note on search). Venue A (5 rows of 8) is in Hà Nội
 * and Venue B (6 rows of 10) in TP.HCM, the first two rows Premium. Event 1 and Event 2 each have
 * one Show at Venue A and one at Venue B, with the agreed schedule and prices; four more Events,
 * one of them Draft, cover every Genre in the two Venues' free slots. Show times are offsets in
 * days from the moment of first startup, so the seeded Shows are always in the future.
 *
 * <p>The Accounts are seeded first. The first seeded Organizer owns Event 1, the Sports Event and
 * the Event of Genre Other; the second owns Event 2, the Conference and the Draft Event.
 *
 * <p>Seeded images ship with the frontend, under {@code /seed/events/}. The Event of Genre Other
 * has none, so the catalogue shows its placeholder.
 */
@Component
@Order(2)
class CatalogueSeeder implements Seeder {

    /** Both demo Venues are in Vietnam; Show times are local to them. */
    private static final ZoneId VENUE_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Duration SHOW_LENGTH = Duration.ofMinutes(150);

    private final Catalogue catalogue;
    private final JdbcClient jdbc;
    private final Clock clock;

    CatalogueSeeder(Catalogue catalogue, JdbcClient jdbc, Clock clock) {
        this.catalogue = catalogue;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void seed() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), VENUE_ZONE);
        List<Long> organizers = jdbc.sql("select id from account where role = 'ORGANIZER' order by id")
                .query(Long.class).list();
        long first = organizers.get(0);
        long second = organizers.get(1);
        long venueA = catalogue.createVenue("Sân khấu Tràng An", "Hà Nội", "18 Lý Thái Tổ, Hoàn Kiếm",
                VENUE_ZONE, 5, 8, 2);
        long venueB = catalogue.createVenue("Nhà hát Bến Nghé", "TP.HCM", "25 Nguyễn Huệ, Quận 1",
                VENUE_ZONE, 6, 10, 2);

        long event1 = catalogue.createEvent(first, "Hòa nhạc Mùa Thu",
                "A string quartet and piano play autumn favourites, from Vivaldi's Four Seasons to Vietnamese folk songs.",
                Genre.CONCERT, "/seed/events/autumn-concert.svg", EventStatus.PUBLISHED);
        long event2 = catalogue.createEvent(second, "Kịch: Chuyến tàu đêm",
                "A drama in two acts about six strangers sharing a sleeper carriage on the night train from Hà Nội to Sài Gòn.",
                Genre.THEATRE, "/seed/events/night-train.svg", EventStatus.PUBLISHED);
        long sports = catalogue.createEvent(first, "Giải bóng bàn mở rộng",
                "Finals day of the open table-tennis championship: men's and women's singles, then mixed doubles.",
                Genre.SPORTS, "/seed/events/table-tennis.svg", EventStatus.PUBLISHED);
        long conference = catalogue.createEvent(second, "Hội nghị Lập trình viên",
                "A day of talks on building reliable web software, with hands-on workshops in the afternoon.",
                Genre.CONFERENCE, "/seed/events/developer-conference.svg", EventStatus.PUBLISHED);
        long other = catalogue.createEvent(first, "Đêm hài độc thoại",
                "Five stand-up comedians, one microphone and no script: an evening of Vietnamese stand-up comedy.",
                Genre.OTHER, null, EventStatus.PUBLISHED);
        long draft = catalogue.createEvent(second, "Nhạc Jazz dưới trăng",
                "An open-air jazz night under the full moon. Line-up to be announced.",
                Genre.CONCERT, "/seed/events/moonlight-jazz.svg", EventStatus.DRAFT);

        show(event1, venueA, today.plusDays(7), LocalTime.of(19, 30), SHOW_LENGTH, new CategoryPrices(150_000, 250_000));
        show(event1, venueB, today.plusDays(8), LocalTime.of(19, 30), SHOW_LENGTH, new CategoryPrices(180_000, 300_000));
        show(event2, venueA, today.plusDays(14), LocalTime.of(20, 0), SHOW_LENGTH, new CategoryPrices(200_000, 350_000));
        show(event2, venueB, today.plusDays(15), LocalTime.of(20, 0), SHOW_LENGTH, new CategoryPrices(220_000, 400_000));
        show(sports, venueB, today.plusDays(10), LocalTime.of(14, 0), Duration.ofHours(4), new CategoryPrices(100_000, 180_000));
        show(conference, venueA, today.plusDays(21), LocalTime.of(8, 30), Duration.ofHours(8), new CategoryPrices(500_000, 900_000));
        show(conference, venueB, today.plusDays(22), LocalTime.of(8, 30), Duration.ofHours(8), new CategoryPrices(500_000, 900_000));
        show(other, venueA, today.plusDays(3), LocalTime.of(20, 0), Duration.ofHours(2), new CategoryPrices(120_000, 200_000));
        show(draft, venueB, today.plusDays(29), LocalTime.of(20, 0), SHOW_LENGTH, new CategoryPrices(250_000, 450_000));
    }

    private void show(long event, long venue, LocalDate date, LocalTime time, Duration length, CategoryPrices prices) {
        Instant startsAt = date.atTime(time).atZone(VENUE_ZONE).toInstant();
        catalogue.createShow(event, venue, startsAt, startsAt.plus(length), prices);
    }
}

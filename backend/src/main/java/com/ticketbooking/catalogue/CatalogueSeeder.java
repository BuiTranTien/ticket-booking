package com.ticketbooking.catalogue;

import com.ticketbooking.seed.Seeder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The agreed demo catalogue (ADR 0001): two Events, each with one Show at Venue A (5 rows of 8)
 * and one at Venue B (6 rows of 10), the first two rows Premium. Show times are offsets in days
 * from the moment of first startup, so the seeded Shows are always in the future, and Shows at
 * one Venue are a week apart.
 */
@Component
@Order(1)
class CatalogueSeeder implements Seeder {

    /** Both demo Venues are in Vietnam; evening start times are local to them. */
    private static final ZoneId VENUE_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Duration SHOW_LENGTH = Duration.ofMinutes(150);

    private final Catalogue catalogue;
    private final Clock clock;

    CatalogueSeeder(Catalogue catalogue, Clock clock) {
        this.catalogue = catalogue;
        this.clock = clock;
    }

    @Override
    public void seed() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), VENUE_ZONE);
        long venueA = catalogue.createVenue("Venue A", VENUE_ZONE, 5, 8, 2);
        long venueB = catalogue.createVenue("Venue B", VENUE_ZONE, 6, 10, 2);
        long event1 = catalogue.createEvent("Event 1");
        long event2 = catalogue.createEvent("Event 2");

        show(event1, venueA, today.plusDays(7), LocalTime.of(19, 30), new CategoryPrices(150_000, 250_000));
        show(event1, venueB, today.plusDays(8), LocalTime.of(19, 30), new CategoryPrices(180_000, 300_000));
        show(event2, venueA, today.plusDays(14), LocalTime.of(20, 0), new CategoryPrices(200_000, 350_000));
        show(event2, venueB, today.plusDays(15), LocalTime.of(20, 0), new CategoryPrices(220_000, 400_000));
    }

    private void show(long event, long venue, LocalDate date, LocalTime time, CategoryPrices prices) {
        Instant startsAt = date.atTime(time).atZone(VENUE_ZONE).toInstant();
        catalogue.createShow(event, venue, startsAt, startsAt.plus(SHOW_LENGTH), prices);
    }
}

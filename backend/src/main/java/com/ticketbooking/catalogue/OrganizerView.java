package com.ticketbooking.catalogue;

import com.ticketbooking.catalogue.CatalogueView.Prices;
import com.ticketbooking.catalogue.CatalogueView.VenueRef;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/**
 * What an Organizer sees of its own Events (ADR 0007): Drafts included, and never anything about
 * the Customers who booked them.
 */
final class OrganizerView {

    private OrganizerView() {
    }

    /** One of the Organizer's Events as its Event list shows it; {@code genre} is null for a Draft without one. */
    record EventListItem(long id, String name, Genre genre, EventStatus status, String imageUrl, int showCount,
                         Instant firstShowStartsAt, Instant lastShowEndsAt) {
    }

    /**
     * One of the Organizer's Events with all its Shows, in start order. {@code publishable} says
     * whether it may be published now; {@code missingForPublishing} names what it lacks otherwise.
     */
    record EventDetail(long id, String name, String description, Genre genre, String imageUrl, EventStatus status,
                       boolean publishable, List<String> missingForPublishing, List<ShowItem> shows) {
    }

    /**
     * A Show of the Organizer's Event. Times are given as instants and, for editing, as local times
     * at its Venue. {@code changeable} is false from the Show's first Hold on (ADR 0007).
     */
    record ShowItem(long id, VenueRef venue, Instant startsAt, Instant endsAt, LocalDateTime localStartsAt,
                    LocalDateTime localEndsAt, boolean salesOpen, boolean changeable, Prices prices, int capacity) {
    }

    /** A seeded Venue a Show can be scheduled at, with its number of Seats in each category. */
    record VenueOption(long id, String name, String city, String address, String timeZone, int standardSeats,
                       int premiumSeats) {
    }

    /** Event Revenue (glossary): the sum of the totals of the Event's Paid Orders, overall and per Show. */
    record EventRevenue(long eventId, String eventName, String currency, long revenue, int ticketsSold, int capacity,
                        List<ShowRevenue> shows) {
    }

    /** One Show's share of Event Revenue, with how many of its ShowSeats Paid Orders bought. */
    record ShowRevenue(long showId, VenueRef venue, Instant startsAt, Instant endsAt, long revenue, int ticketsSold,
                       int capacity) {
    }
}

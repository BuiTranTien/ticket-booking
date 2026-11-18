package com.ticketbooking.catalogue;

import java.time.Instant;
import java.util.List;

/**
 * What anonymous visitors may see of the catalogue. A ShowSeat is only ever "available" or not:
 * nothing here says who holds it, whether it is held or Sold, or until when.
 */
final class CatalogueView {

    private CatalogueView() {
    }

    record EventSummary(long id, String name, List<ShowSummary> shows) {
    }

    /** {@code salesOpen} is false from the Show's start time on, its Sales Cutoff, by the application Clock. */
    record ShowSummary(long id, Instant startsAt, Instant endsAt, boolean salesOpen, VenueRef venue, Prices prices) {
    }

    /**
     * {@code salesOpen} is false from the Show's start time on, its Sales Cutoff: no seat can then be
     * held, whatever its availability.
     */
    record ShowDetail(long id, EventRef event, VenueRef venue, Instant startsAt, Instant endsAt, boolean salesOpen,
                      Prices prices, List<ShowSeatView> seats) {
    }

    record EventRef(long id, String name) {
    }

    /** {@code timeZone} is the IANA zone that Show times at this Venue are local to. */
    record VenueRef(long id, String name, String timeZone) {
    }

    /** The Show's category prices in whole dong. */
    record Prices(String currency, long standard, long premium) {

        Prices(long standard, long premium) {
            this("VND", standard, premium);
        }
    }

    /** One ShowSeat on the seat map, labelled and placed by its physical Seat. */
    record ShowSeatView(long id, String label, String row, int number, SeatCategory category, long price,
                        boolean available) {
    }
}

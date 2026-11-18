package com.ticketbooking.hold;

import com.ticketbooking.catalogue.SeatCategory;
import java.time.Instant;
import java.util.List;

/**
 * A Hold as its owner sees it. Only the owner ever receives this: other Customers see the
 * ShowSeats as unavailable on the seat map, without identity or countdown.
 *
 * <p>{@code status} is judged by the server Clock at {@code serverTime}: a Hold is {@code EXPIRED}
 * from its deadline on, whether or not anything has touched it since. The browser counts down
 * from {@code deadline - serverTime}, so a wrong clock on the Customer's device does not matter.
 *
 * <p>{@code revision} grows each time the Hold's selection is replaced. Replacing or cancelling it
 * names the revision the browser last saw, so a change from a stale tab is rejected instead of applied.
 *
 * <p>Once checked out (ADR 0004) a Hold is {@code CHECKED_OUT} for good and never changes again:
 * its reservation lives on as the Order {@code orderId}, which is {@code null} for any other Hold.
 */
public record HoldView(long id, int revision, HoldStatus status, Instant deadline, Instant serverTime, ShowRef show,
                       List<HeldSeat> seats, Long orderId) {

    public enum HoldStatus {
        ACTIVE,
        CANCELLED,
        EXPIRED,
        /** Turned into a Pending Order, which now holds the reservation whatever became of it since. */
        CHECKED_OUT
    }

    /** The Show a Hold is for, so a Customer looking at another Show can find their Hold. */
    public record ShowRef(long id, String eventName, String venueName, String venueTimeZone, Instant startsAt,
                   Instant endsAt) {
    }

    /** One held ShowSeat with its seat label, category and price in whole dong. */
    public record HeldSeat(long id, String label, SeatCategory category, long price) {
    }
}

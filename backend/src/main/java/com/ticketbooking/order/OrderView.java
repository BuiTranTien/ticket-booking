package com.ticketbooking.order;

import com.ticketbooking.catalogue.SeatCategory;
import java.time.Instant;
import java.util.List;

/**
 * An Order as its owner sees it, with the per-seat prices and total locked when it was created.
 *
 * <p>{@code status} is judged by the server Clock at {@code serverTime}: a Pending Order is
 * {@code EXPIRED} from its deadline on, whether or not anything has touched it since. The browser
 * counts down from {@code deadline - serverTime}, so a wrong clock on the Customer's device does
 * not matter. The deadline is always the one of the Hold the Order was checked out from.
 */
public record OrderView(long id, OrderStatus status, Instant deadline, Instant serverTime, ShowRef show,
                 List<OrderedSeat> seats, long total) {

    public enum OrderStatus {
        PENDING,
        PAID,
        EXPIRED,
        CANCELLED
    }

    /** The Show the Order is for. */
    public record ShowRef(long id, String eventName, String venueName, String venueTimeZone, Instant startsAt,
                   Instant endsAt) {
    }

    /** One ShowSeat of the Order with its seat label, category and locked price in whole dong. */
    public record OrderedSeat(long id, String label, SeatCategory category, long price) {
    }
}

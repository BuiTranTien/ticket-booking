package com.ticketbooking.admin;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The Admin dashboard (ADR 0006) at {@code serverTime}. {@code ordersByStatus} counts every Order
 * by its status now, a Pending Order counting as Expired from its deadline on; {@code revenue} is
 * the sum of the totals of all Paid Orders, in whole dong. {@code ticketsSoldPerShow} lists every
 * Show in start order. {@code failedOrderConfirmations} counts the Order Confirmations marked
 * Failed after their last attempt (ADR 0008).
 */
public record AdminDashboard(Instant serverTime, Map<String, Long> ordersByStatus, String currency, long revenue,
                             List<ShowSales> ticketsSoldPerShow, Map<String, Long> accountsByRole,
                             long failedOrderConfirmations) {

    /** The Tickets sold for one Show out of its capacity. */
    public record ShowSales(long showId, long eventId, String eventName, Venue venue, Instant startsAt,
                            Instant endsAt, int ticketsSold, int capacity) {
    }

    /** {@code timeZone} is the IANA zone that Show times at this Venue are local to. */
    public record Venue(long id, String name, String city, String timeZone) {
    }
}

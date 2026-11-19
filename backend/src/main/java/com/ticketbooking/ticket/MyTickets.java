package com.ticketbooking.ticket;

import com.ticketbooking.order.OrderView.ShowRef;
import java.time.Instant;
import java.util.List;

/**
 * "My tickets": the signed-in Customer's own Tickets grouped by Show and then by Paid Order, newest
 * first. A Show's group comes where its newest Order does, and its Orders are newest first;
 * Tickets are in seat-map order. {@code hasTakenPlace} is judged by the server Clock at
 * {@code serverTime}: from the Show's start on, it has taken place, and its Tickets stay Valid.
 */
public record MyTickets(Instant serverTime, List<ShowTickets> shows) {

    /** The Customer's Tickets for one Show. */
    public record ShowTickets(ShowRef show, boolean hasTakenPlace, List<PaidOrderTickets> orders) {
    }

    /** The Tickets one Paid Order issued, at {@code paidAt}. */
    public record PaidOrderTickets(long id, Instant paidAt, List<TicketView> tickets) {
    }
}

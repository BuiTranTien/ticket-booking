package com.ticketbooking.ticket;

/**
 * The Ticket a Ticket code identifies: the purchased Show and ShowSeat it is Valid for. Returned
 * only by the internal lookup {@link Tickets#resolve}, never over HTTP.
 */
public record ResolvedTicket(long ticketId, TicketStatus status, long showId, long showSeatId, String seatLabel) {
}

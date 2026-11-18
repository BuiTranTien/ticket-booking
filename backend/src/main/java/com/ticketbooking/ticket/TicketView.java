package com.ticketbooking.ticket;

import com.ticketbooking.catalogue.SeatCategory;
import java.time.Instant;

/**
 * A Ticket as it appears in a list: the Sold ShowSeat it proves and its short Ticket reference.
 * The secret Ticket code is never part of a list; only the owner-only Ticket API returns it.
 */
public record TicketView(long id, String reference, long showSeatId, String seatLabel, SeatCategory category,
                         Instant issuedAt) {
}

package com.ticketbooking.ticket;

import com.ticketbooking.catalogue.SeatCategory;
import java.time.Instant;

/**
 * A Ticket as it appears in a list: the Sold ShowSeat it proves, its short Ticket reference and
 * its status. The secret Ticket code is never part of a list; only the owner-only Ticket API
 * returns it. Nor is a price or anything personal.
 */
public record TicketView(long id, String reference, long showSeatId, String seatLabel, SeatCategory category,
                         TicketStatus status, Instant issuedAt) {
}

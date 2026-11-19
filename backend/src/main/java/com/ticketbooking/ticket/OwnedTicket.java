package com.ticketbooking.ticket;

import com.ticketbooking.catalogue.SeatCategory;
import com.ticketbooking.order.OrderView.ShowRef;
import java.time.Instant;

/**
 * One Ticket as its owner opens it, from the owner-only Ticket API: the only response that carries
 * the secret Ticket {@code code}, which the browser draws as the Ticket's QR. It has no price and
 * nothing personal. {@code hasTakenPlace} is judged by the server Clock at {@code serverTime}.
 */
public record OwnedTicket(long id, String reference, String code, TicketStatus status, String seatLabel,
                          SeatCategory category, long orderId, ShowRef show, boolean hasTakenPlace,
                          Instant serverTime) {
}

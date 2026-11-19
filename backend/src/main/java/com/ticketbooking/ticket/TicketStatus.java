package com.ticketbooking.ticket;

/**
 * A Ticket's one effective state (glossary: Ticket). The demo has no check-in, used state,
 * transfer, cancellation or refund, so a Ticket is Valid from issuance on, also after its Show
 * has taken place.
 */
public enum TicketStatus {
    VALID
}

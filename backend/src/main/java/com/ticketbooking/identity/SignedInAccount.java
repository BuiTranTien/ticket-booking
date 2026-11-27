package com.ticketbooking.identity;

import java.util.UUID;

/**
 * The Account a request acts for, taken from its verified access token and an active session
 * (ADR 0002). Endpoints get it with {@code @AuthenticationPrincipal SignedInAccount} and never
 * accept an Account id from the client. Booking endpoints are open only to Customers and the
 * Organizer endpoints only to Organizers (ADR 0006), so there {@code id} is that Customer's or
 * Organizer's id.
 */
public record SignedInAccount(long id, UUID sessionId, Role role) {
}

package com.ticketbooking.identity;

import java.util.UUID;

/**
 * The Customer a request acts for, taken from its verified access token and an active session
 * (ADR 0002). Booking actions get it with {@code @AuthenticationPrincipal SignedInCustomer} and
 * never accept a Customer id from the client.
 */
public record SignedInCustomer(long id, UUID sessionId) {
}

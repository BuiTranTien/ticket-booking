package com.ticketbooking.shared.web;

/**
 * A request the API refuses because of the current state of what it would change; answered 409.
 * {@code message} says why, without echoing the request.
 */
public final class Conflict extends RuntimeException {

    public Conflict(String message) {
        super(message, null, false, false);
    }
}

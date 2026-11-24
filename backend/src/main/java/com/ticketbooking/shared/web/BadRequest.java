package com.ticketbooking.shared.web;

/** A request the API refuses as malformed; {@code message} says why, without echoing the request. */
public final class BadRequest extends RuntimeException {

    public BadRequest(String message) {
        super(message, null, false, false);
    }
}

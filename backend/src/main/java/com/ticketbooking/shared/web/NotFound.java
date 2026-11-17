package com.ticketbooking.shared.web;

/**
 * The one Not Found answer for a resource the signed-in Customer may not see (ADR 0002). Throw it
 * both when the resource does not exist and when another Customer owns it: the response is the
 * same in both cases, so it reveals neither ownership nor contents. Look owned resources up by
 * their id and the session's Customer together, so the two cases are never told apart in code.
 */
public final class NotFound extends RuntimeException {

    public NotFound() {
        super("Not found", null, false, false);
    }
}

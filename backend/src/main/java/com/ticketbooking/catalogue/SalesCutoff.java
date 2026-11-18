package com.ticketbooking.catalogue;

import java.time.Instant;

/**
 * The Sales Cutoff (glossary): sales for a Show close at the moment it starts, the start time
 * itself included, by the application Clock. The one rule the catalogue and Holds both follow.
 */
public final class SalesCutoff {

    private SalesCutoff() {
    }

    /** Whether a Show starting at {@code startsAt} is still open for booking at {@code now}. */
    public static boolean salesOpen(Instant startsAt, Instant now) {
        return now.isBefore(startsAt);
    }
}

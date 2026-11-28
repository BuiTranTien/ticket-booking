package com.ticketbooking.audit;

import java.time.Instant;
import java.util.List;

/**
 * One page of Audit Entries, newest first: {@code items} are the entries on page {@code page}
 * (from 0) of {@code totalPages}, at most {@code size} of them, out of {@code totalItems} matching.
 */
public record AuditEntryPage(List<AuditEntryView> items, int page, int size, long totalItems, long totalPages) {

    /** Who made one change, what was done to which Event, Show or Account, when, and a summary. */
    public record AuditEntryView(long id, Actor actor, AuditAction action, AuditTarget targetType, long targetId,
                                 String summary, Instant createdAt) {
    }

    /** The Organizer or Admin who made the change; {@code role} is its Role's name. */
    public record Actor(long id, String email, String fullName, String role) {
    }
}

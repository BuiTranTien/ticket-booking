package com.ticketbooking.audit;

/** What an Audit Entry records was done. */
public enum AuditAction {
    EVENT_CREATED,
    EVENT_UPDATED,
    EVENT_IMAGE_CHANGED,
    EVENT_PUBLISHED,
    EVENT_UNPUBLISHED,
    SHOW_CREATED,
    SHOW_UPDATED,
    SHOW_REMOVED,
    ORGANIZER_CREATED,
    ACCOUNT_LOCKED,
    ACCOUNT_UNLOCKED
}

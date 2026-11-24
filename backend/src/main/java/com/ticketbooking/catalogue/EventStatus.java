package com.ticketbooking.catalogue;

/**
 * An Event is Draft or Published, nothing else (ADR 0007). Only Published Events are in the public
 * catalogue; "Past" is derived from the end of the last Show and never stored.
 */
public enum EventStatus {
    DRAFT,
    PUBLISHED
}

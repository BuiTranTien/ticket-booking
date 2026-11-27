package com.ticketbooking.identity;

/** What an Account may do (ADR 0006). An Account has exactly one Role, and it never changes. */
public enum Role {
    CUSTOMER,
    ORGANIZER,
    ADMIN
}

package com.ticketbooking.support;

import com.ticketbooking.support.TestCustomers.Credentials;

/**
 * The seeded Organizers and Admin (ADR 0006), as documented in the README. Organizer 1 owns Event 1
 * and Organizer 2 owns Event 2 of the seeded catalogue. The seeded Customers are in
 * {@link TestCustomers}.
 */
public final class SeedAccounts {

    public static final Credentials ORGANIZER_1 = new Credentials("organizer1@example.com", "organizer1-password");
    public static final Credentials ORGANIZER_2 = new Credentials("organizer2@example.com", "organizer2-password");
    public static final Credentials ADMIN = new Credentials("admin@example.com", "admin-password");

    private SeedAccounts() {
    }
}

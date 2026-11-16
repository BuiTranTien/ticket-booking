package com.ticketbooking.seed;

/**
 * Inserts runtime seed data into an empty, freshly migrated schema. Features that need seed
 * data (catalogue, Customers) contribute one implementation each. Seeders run in
 * {@link org.springframework.core.annotation.Order} order at startup and whenever a test
 * resets the database, so they must only insert, never assume earlier data.
 */
public interface Seeder {

    void seed();
}

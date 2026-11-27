package com.ticketbooking.support;

import com.ticketbooking.seed.SeedRunner;
import org.flywaydb.core.Flyway;

/**
 * Returns the database to its freshly seeded state: drops every object, re-runs all migrations
 * and the runtime seed, with the Clock back at {@link MutableClock#DEFAULT_INSTANT} and the
 * {@link Mailbox} empty. Runs before every {@link IntegrationTest} class, and race cases call it
 * before each repetition.
 */
public final class FreshDatabase {

    private final Flyway flyway;
    private final SeedRunner seedRunner;
    private final MutableClock clock;
    private final Mailbox mailbox;

    FreshDatabase(Flyway flyway, SeedRunner seedRunner, MutableClock clock, Mailbox mailbox) {
        this.flyway = flyway;
        this.seedRunner = seedRunner;
        this.clock = clock;
        this.mailbox = mailbox;
    }

    public void reset() {
        clock.reset();
        flyway.clean();
        flyway.migrate();
        seedRunner.seedIfEmpty();
        mailbox.clear();
    }
}

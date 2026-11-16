package com.ticketbooking.seed;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seeds the database on first startup. A database is considered already seeded once the
 * {@code seed_marker} row exists, so restarts keep existing data and only recreating the
 * database volume re-seeds it.
 */
@Component
public class SeedRunner implements ApplicationRunner {

    private final ObjectProvider<Seeder> seeders;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public SeedRunner(ObjectProvider<Seeder> seeders, JdbcClient jdbc, TransactionTemplate transaction) {
        this.seeders = seeders;
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedIfEmpty();
    }

    public void seedIfEmpty() {
        transaction.executeWithoutResult(status -> {
            int inserted = jdbc.sql("insert into seed_marker (id) values (1) on conflict do nothing").update();
            if (inserted == 1) {
                seeders.orderedStream().forEach(Seeder::seed);
            }
        });
    }
}

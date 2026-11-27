package com.ticketbooking.identity;

import com.ticketbooking.seed.Seeder;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * The demo Accounts (ADR 0006), whose credentials are documented in the README: two Customers with
 * equal privileges, two Organizers and the one Admin. Visitors can register further Customers;
 * Admins come only from here. Runs before the catalogue, whose seeded Events the Organizers own:
 * Event 1 the first Organizer's, Event 2 the second's.
 */
@Component
@Order(1)
class AccountSeeder implements Seeder {

    /** In creation order, so the first Organizer has the lower id. */
    private static final List<Seeded> ACCOUNTS = List.of(
            new Seeded("customer1@example.com", "customer1-password", "Customer 1", Role.CUSTOMER),
            new Seeded("customer2@example.com", "customer2-password", "Customer 2", Role.CUSTOMER),
            new Seeded("organizer1@example.com", "organizer1-password", "Organizer 1", Role.ORGANIZER),
            new Seeded("organizer2@example.com", "organizer2-password", "Organizer 2", Role.ORGANIZER),
            new Seeded("admin@example.com", "admin-password", "Admin", Role.ADMIN));

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final Clock clock;
    /** BCrypt is slow on purpose and tests re-seed often, so each password is hashed once per run. */
    private final Map<String, String> hashes = new ConcurrentHashMap<>();

    AccountSeeder(JdbcClient jdbc, PasswordEncoder passwords, Clock clock) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.clock = clock;
    }

    @Override
    public void seed() {
        Timestamp now = Timestamp.from(clock.instant());
        ACCOUNTS.forEach(account -> jdbc.sql("""
                        insert into account (email, password_hash, role, full_name, created_at)
                        values (?, ?, ?, ?, ?)""")
                .params(account.email(), hashes.computeIfAbsent(account.password(), passwords::encode),
                        account.role().name(), account.fullName(), now)
                .update());
    }

    private record Seeded(String email, String password, String fullName, Role role) {
    }
}

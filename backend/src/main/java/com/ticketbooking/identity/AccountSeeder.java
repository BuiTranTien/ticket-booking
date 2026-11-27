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
 * The two demo Customers (ADR 0002), with equal privileges. Their credentials are documented in
 * the README. Visitors can register further Customers.
 */
@Component
@Order(2)
class AccountSeeder implements Seeder {

    private static final List<Seeded> CUSTOMERS = List.of(
            new Seeded("customer1@example.com", "customer1-password", "Customer 1"),
            new Seeded("customer2@example.com", "customer2-password", "Customer 2"));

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
        CUSTOMERS.forEach(customer -> jdbc.sql("""
                        insert into account (email, password_hash, role, full_name, created_at)
                        values (?, ?, 'CUSTOMER', ?, ?)""")
                .params(customer.email(), hashes.computeIfAbsent(customer.password(), passwords::encode),
                        customer.fullName(), now)
                .update());
    }

    private record Seeded(String email, String password, String fullName) {
    }
}

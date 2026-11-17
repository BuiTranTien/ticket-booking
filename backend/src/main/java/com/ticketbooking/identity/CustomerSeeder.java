package com.ticketbooking.identity;

import com.ticketbooking.seed.Seeder;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * The two demo Customers (ADR 0002), with equal privileges. Their credentials are documented in
 * the README; there is no registration, so these are the only accounts.
 */
@Component
@Order(2)
class CustomerSeeder implements Seeder {

    private static final Map<String, String> ACCOUNTS = new TreeMap<>(Map.of(
            "customer1@example.com", "customer1-password",
            "customer2@example.com", "customer2-password"));

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    /** BCrypt is slow on purpose and tests re-seed often, so each password is hashed once per run. */
    private final Map<String, String> hashes = new ConcurrentHashMap<>();

    CustomerSeeder(JdbcClient jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    @Override
    public void seed() {
        ACCOUNTS.forEach((email, password) -> jdbc.sql("insert into customer (email, password_hash) values (?, ?)")
                .params(email, hashes.computeIfAbsent(password, passwords::encode))
                .update());
    }
}

package com.ticketbooking.support;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Customers beyond the two seeded ones, as many as a case needs (docs/verification-cases.md).
 * Every one can sign in with {@link #PASSWORD}.
 */
public final class TestCustomers {

    /** The seeded demo accounts, as documented in the README. */
    public static final Credentials CUSTOMER_1 = new Credentials("customer1@example.com", "customer1-password");
    public static final Credentials CUSTOMER_2 = new Credentials("customer2@example.com", "customer2-password");

    public static final String PASSWORD = "test-customer-password";

    private final JdbcClient jdbc;
    private final ApiClient api;
    private final String passwordHash;

    TestCustomers(JdbcClient jdbc, ApiClient api, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.api = api;
        this.passwordHash = passwords.encode(PASSWORD);
    }

    /** A new Customer with a unique email; returns its id. */
    public long create() {
        return create(UUID.randomUUID() + "@example.test");
    }

    public long create(String email) {
        return jdbc.sql("""
                        insert into account (email, password_hash, role, full_name, created_at)
                        values (?, ?, 'CUSTOMER', 'Test Customer', now()) returning id""")
                .params(email, passwordHash).query(Long.class).single();
    }

    public BrowserSession signIn(Credentials credentials) {
        return api.signIn(credentials.email(), credentials.password());
    }

    public record Credentials(String email, String password) {
    }
}

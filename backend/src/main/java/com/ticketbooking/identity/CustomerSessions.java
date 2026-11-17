package com.ticketbooking.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Sign-in sessions (ADR 0002). Signing in starts a session with a random refresh token and a
 * fixed seven-day expiry; refreshing issues a new 15-minute access token for the same session and
 * never moves that expiry. Revoking a session ends its refresh token and every access token
 * issued for it at once, and leaves the Customer's other sessions alone.
 */
@Component
class CustomerSessions {

    static final Duration LIFETIME = Duration.ofDays(7);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final AccessTokens accessTokens;
    private final Clock clock;
    /** Checked against when the email is unknown, so both refusals take as long. */
    private final String unknownCustomerHash;

    CustomerSessions(JdbcClient jdbc, PasswordEncoder passwords, AccessTokens accessTokens, Clock clock) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.accessTokens = accessTokens;
        this.clock = clock;
        this.unknownCustomerHash = passwords.encode("no such customer");
    }

    /** A new session for the Customer with these credentials, or empty if they do not match. */
    Optional<Issued> signIn(String email, String password) {
        Optional<Credentials> customer = jdbc.sql("select id, email, password_hash from customer where email = lower(?)")
                .param(email.strip())
                .query((rs, row) -> new Credentials(rs.getLong("id"), rs.getString("email"), rs.getString("password_hash")))
                .optional();
        boolean matches = passwords.matches(password, customer.map(Credentials::passwordHash).orElse(unknownCustomerHash));
        if (customer.isEmpty() || !matches) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        UUID session = UUID.randomUUID();
        String refreshToken = newRefreshToken();
        Instant expiresAt = now.plus(LIFETIME);
        jdbc.sql("""
                        insert into customer_session (id, customer_id, refresh_token_hash, created_at, expires_at)
                        values (?, ?, ?, ?, ?)""")
                .params(session, customer.get().id(), hash(refreshToken), Timestamp.from(now), Timestamp.from(expiresAt))
                .update();
        return Optional.of(issue(new ActiveSession(session, customer.get().id(), customer.get().email(), expiresAt),
                refreshToken, now));
    }

    /** A new access token for the active session of this refresh token, or empty if it has ended. */
    Optional<Issued> refresh(String refreshToken) {
        Instant now = clock.instant();
        return jdbc.sql("""
                        select s.id, s.customer_id, c.email, s.expires_at
                        from customer_session s join customer c on c.id = s.customer_id
                        where s.refresh_token_hash = ? and s.revoked_at is null and s.expires_at > ?""")
                .params(hash(refreshToken), Timestamp.from(now))
                .query((rs, row) -> new ActiveSession(rs.getObject("id", UUID.class), rs.getLong("customer_id"),
                        rs.getString("email"), rs.getTimestamp("expires_at").toInstant()))
                .optional()
                .map(session -> issue(session, refreshToken, now));
    }

    /** Ends the session of this refresh token, if it is still active. */
    void revoke(String refreshToken) {
        jdbc.sql("update customer_session set revoked_at = ? where refresh_token_hash = ? and revoked_at is null")
                .params(Timestamp.from(clock.instant()), hash(refreshToken))
                .update();
    }

    boolean isActive(UUID session) {
        return jdbc.sql("""
                        select exists (
                            select 1 from customer_session where id = ? and revoked_at is null and expires_at > ?)""")
                .params(session, Timestamp.from(clock.instant()))
                .query(Boolean.class)
                .single();
    }

    /** An access token never outlives its session. */
    private Issued issue(ActiveSession session, String refreshToken, Instant now) {
        Instant accessExpiresAt = min(now.plus(AccessTokens.LIFETIME), session.expiresAt());
        String accessToken = accessTokens.issue(session.customerId(), session.id(), now, accessExpiresAt);
        return new Issued(accessToken, accessExpiresAt, refreshToken, session.expiresAt(), session.email());
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static String newRefreshToken() {
        byte[] token = new byte[32];
        RANDOM.nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    private static byte[] hash(String refreshToken) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What a sign-in or refresh hands to the browser. */
    record Issued(String accessToken, Instant accessTokenExpiresAt, String refreshToken, Instant sessionExpiresAt,
                  String email) {
    }

    private record Credentials(long id, String email, String passwordHash) {
    }

    private record ActiveSession(UUID id, long customerId, String email, Instant expiresAt) {
    }
}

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
 * Sign-in Sessions (ADR 0002, ADR 0006). Signing in starts a Session with a random refresh token
 * and a fixed seven-day expiry; refreshing issues a new 15-minute access token for the same
 * Session and never moves that expiry. Revoking a Session ends its refresh token and every access
 * token issued for it at once, and leaves the Account's other Sessions alone.
 */
@Component
class AccountSessions {

    static final Duration LIFETIME = Duration.ofDays(7);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final AccessTokens accessTokens;
    private final Clock clock;
    /** Checked against when the email is unknown, so both refusals take as long. */
    private final String unknownAccountHash;

    AccountSessions(JdbcClient jdbc, PasswordEncoder passwords, AccessTokens accessTokens, Clock clock) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.accessTokens = accessTokens;
        this.clock = clock;
        this.unknownAccountHash = passwords.encode("no such account");
    }

    /** A new Session for the Account with these credentials, or empty if they do not match. */
    Optional<Issued> signIn(String email, String password) {
        Optional<Credentials> account = jdbc.sql("select id, password_hash from account where email = lower(?)")
                .param(email.strip())
                .query((rs, row) -> new Credentials(rs.getLong("id"), rs.getString("password_hash")))
                .optional();
        boolean matches = passwords.matches(password, account.map(Credentials::passwordHash).orElse(unknownAccountHash));
        if (account.isEmpty() || !matches) {
            return Optional.empty();
        }
        return Optional.of(start(account.get().id()));
    }

    /** Starts a new Session for this Account, exactly as a successful sign-in does. */
    Issued start(long account) {
        Instant now = clock.instant();
        UUID session = UUID.randomUUID();
        String refreshToken = newRefreshToken();
        Instant expiresAt = now.plus(LIFETIME);
        jdbc.sql("""
                        insert into account_session (id, account_id, refresh_token_hash, created_at, expires_at)
                        values (?, ?, ?, ?, ?)""")
                .params(session, account, hash(refreshToken), Timestamp.from(now), Timestamp.from(expiresAt))
                .update();
        return issue(new ActiveSession(session, account, expiresAt), refreshToken, now);
    }

    /** A new access token for the active Session of this refresh token, or empty if it has ended. */
    Optional<Issued> refresh(String refreshToken) {
        Instant now = clock.instant();
        return jdbc.sql("""
                        select id, account_id, expires_at from account_session
                        where refresh_token_hash = ? and revoked_at is null and expires_at > ?""")
                .params(hash(refreshToken), Timestamp.from(now))
                .query((rs, row) -> new ActiveSession(rs.getObject("id", UUID.class), rs.getLong("account_id"),
                        rs.getTimestamp("expires_at").toInstant()))
                .optional()
                .map(session -> issue(session, refreshToken, now));
    }

    /** Ends the Session of this refresh token, if it is still active. */
    void revoke(String refreshToken) {
        jdbc.sql("update account_session set revoked_at = ? where refresh_token_hash = ? and revoked_at is null")
                .params(Timestamp.from(clock.instant()), hash(refreshToken))
                .update();
    }

    /** Ends every active Session of this Account except {@code kept}. */
    void revokeOthers(long account, UUID kept) {
        jdbc.sql("update account_session set revoked_at = ? where account_id = ? and id <> ? and revoked_at is null")
                .params(Timestamp.from(clock.instant()), account, kept)
                .update();
    }

    boolean isActive(UUID session) {
        return jdbc.sql("""
                        select exists (
                            select 1 from account_session where id = ? and revoked_at is null and expires_at > ?)""")
                .params(session, Timestamp.from(clock.instant()))
                .query(Boolean.class)
                .single();
    }

    /** An access token never outlives its Session. */
    private Issued issue(ActiveSession session, String refreshToken, Instant now) {
        Instant accessExpiresAt = min(now.plus(AccessTokens.LIFETIME), session.expiresAt());
        AccountView account = AccountView.of(jdbc, session.accountId());
        String accessToken = accessTokens.issue(session.accountId(), account.role(), session.id(), now, accessExpiresAt);
        return new Issued(accessToken, accessExpiresAt, refreshToken, session.expiresAt(), account);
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

    /** What a sign-in, registration or refresh hands to the browser. */
    record Issued(String accessToken, Instant accessTokenExpiresAt, String refreshToken, Instant sessionExpiresAt,
                  AccountView account) {
    }

    private record Credentials(long id, String passwordHash) {
    }

    private record ActiveSession(UUID id, long accountId, Instant expiresAt) {
    }
}

package com.ticketbooking.identity;

import com.ticketbooking.identity.AccountSessions.Issued;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creating Accounts and changing their passwords (ADR 0006). Self-registration always creates a
 * Customer and starts its first Session; there is no email verification or password recovery.
 * Emails are stored lower-case, so an email is taken whatever its case. Changing a password ends
 * the Account's other Sessions, so whoever knew the old one is signed out everywhere else.
 */
@Component
class Accounts {

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final AccountSessions sessions;
    private final TransactionTemplate transaction;
    private final Clock clock;

    Accounts(JdbcClient jdbc, PasswordEncoder passwords, AccountSessions sessions, TransactionTemplate transaction,
             Clock clock) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.sessions = sessions;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** A new Customer, signed in with its first Session, or empty if an Account already has this email. */
    Optional<Issued> register(String email, String password, String fullName) {
        String passwordHash = passwords.encode(password);
        return transaction.execute(status -> jdbc.sql("""
                        insert into account (email, password_hash, role, full_name, created_at)
                        values (lower(?), ?, 'CUSTOMER', ?, ?)
                        on conflict (email) do nothing
                        returning id""")
                .params(email, passwordHash, fullName, Timestamp.from(clock.instant()))
                .query(Long.class)
                .optional()
                .map(sessions::start));
    }

    /**
     * Replaces the Account's password if {@code currentPassword} is its password now, and ends all
     * of its Sessions but {@code kept} in the same transaction. False, changing nothing, otherwise.
     */
    boolean changePassword(long account, UUID kept, String currentPassword, String newPassword) {
        String newHash = passwords.encode(newPassword);
        return transaction.execute(status -> {
            String currentHash = jdbc.sql("select password_hash from account where id = ? for no key update")
                    .param(account).query(String.class).single();
            if (!passwords.matches(currentPassword, currentHash)) {
                return false;
            }
            jdbc.sql("update account set password_hash = ? where id = ?").params(newHash, account).update();
            sessions.revokeOthers(account, kept);
            return true;
        });
    }
}

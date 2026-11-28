package com.ticketbooking.identity;

import com.ticketbooking.audit.AuditAction;
import com.ticketbooking.audit.AuditLog;
import com.ticketbooking.audit.AuditTarget;
import com.ticketbooking.identity.AccountSessions.Issued;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creating Accounts and changing their passwords (ADR 0006). Self-registration always creates a
 * Customer and starts its first Session; there is no email verification or password recovery.
 * Only an Admin creates Organizers, and Admins come only from the seed.
 * Emails are stored lower-case, so an email is taken whatever its case. Changing a password ends
 * the Account's other Sessions, so whoever knew the old one is signed out everywhere else.
 */
@Component
class Accounts {

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;
    private final AccountSessions sessions;
    private final TransactionTemplate transaction;
    private final AuditLog audit;
    private final Clock clock;

    Accounts(JdbcClient jdbc, PasswordEncoder passwords, AccountSessions sessions, TransactionTemplate transaction,
             AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.sessions = sessions;
        this.transaction = transaction;
        this.audit = audit;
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
     * A new Organizer with this temporary password, created by {@code admin} (ADR 0006) with an
     * Audit Entry, or empty if an Account already has this email. It signs in with the temporary
     * password and then changes it.
     */
    Optional<Long> createOrganizer(long admin, String email, String temporaryPassword, String fullName) {
        String passwordHash = passwords.encode(temporaryPassword);
        return transaction.execute(status -> {
            Optional<Long> organizer = jdbc.sql("""
                            insert into account (email, password_hash, role, full_name, created_at)
                            values (lower(?), ?, 'ORGANIZER', ?, ?)
                            on conflict (email) do nothing
                            returning id""")
                    .params(email, passwordHash, fullName, Timestamp.from(clock.instant()))
                    .query(Long.class)
                    .optional();
            organizer.ifPresent(id -> audit.record(admin, AuditAction.ORGANIZER_CREATED, AuditTarget.ACCOUNT, id,
                    "Created Organizer \"" + fullName + "\" <" + email.toLowerCase(Locale.ROOT) + ">"));
            return organizer;
        });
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

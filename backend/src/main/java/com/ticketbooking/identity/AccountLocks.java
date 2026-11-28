package com.ticketbooking.identity;

import com.ticketbooking.audit.AuditAction;
import com.ticketbooking.audit.AuditLog;
import com.ticketbooking.audit.AuditTarget;
import com.ticketbooking.shared.web.Conflict;
import com.ticketbooking.shared.web.NotFound;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Locking and unlocking Accounts (glossary: Locked Account, ADR 0006). Locking bars sign-in and
 * ends all of the Account's Sessions at once, in the same transaction. It changes nothing else:
 * its Holds and Pending Orders run to their deadlines, its Tickets stay valid, and a locked
 * Organizer's Published Events stay on sale. Any Account but an Admin can be locked. Each change
 * writes an Audit Entry in the same transaction; locking a locked Account, or unlocking an unlocked
 * one, changes nothing and writes none.
 */
@Component
class AccountLocks {

    private static final String ADMIN_REFUSAL = "Admins cannot be locked.";

    private final JdbcClient jdbc;
    private final AccountSessions sessions;
    private final AuditLog audit;
    private final Clock clock;

    AccountLocks(JdbcClient jdbc, AccountSessions sessions, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    /** {@code admin} locks the Account, with an Audit Entry; nothing changes if it is already locked. */
    @Transactional
    public void lock(long admin, long account) {
        AccountState state = stateForUpdate(account);
        if (state.locked()) {
            return;
        }
        jdbc.sql("update account set locked_at = ? where id = ?")
                .params(Timestamp.from(clock.instant()), account).update();
        sessions.revokeAll(account);
        audit.record(admin, AuditAction.ACCOUNT_LOCKED, AuditTarget.ACCOUNT, account, "Locked " + state.describe());
    }

    /**
     * {@code admin} unlocks the Account, with an Audit Entry, so it can sign in again; its ended
     * Sessions stay ended. Nothing changes if it is not locked.
     */
    @Transactional
    public void unlock(long admin, long account) {
        AccountState state = stateForUpdate(account);
        if (!state.locked()) {
            return;
        }
        jdbc.sql("update account set locked_at = null where id = ?").param(account).update();
        audit.record(admin, AuditAction.ACCOUNT_UNLOCKED, AuditTarget.ACCOUNT, account, "Unlocked " + state.describe());
    }

    /**
     * The Account as it is now, holding its row until the transaction ends so concurrent locks and
     * unlocks take turns. Not Found if there is no such Account; refused for an Admin.
     */
    private AccountState stateForUpdate(long account) {
        AccountState state = jdbc.sql("""
                        select email, role, locked_at is not null as locked from account where id = ?
                        for no key update""")
                .param(account)
                .query((rs, row) -> new AccountState(rs.getString("email"), Role.valueOf(rs.getString("role")),
                        rs.getBoolean("locked")))
                .optional()
                .orElseThrow(NotFound::new);
        if (state.role() == Role.ADMIN) {
            throw new Conflict(ADMIN_REFUSAL);
        }
        return state;
    }

    private record AccountState(String email, Role role, boolean locked) {

        /** Such as "Customer customer1@example.com". */
        String describe() {
            String name = role.name();
            return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT) + " " + email;
        }
    }
}

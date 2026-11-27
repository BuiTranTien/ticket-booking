package com.ticketbooking.audit;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audit Entries (ADR 0006): one permanent record of each change an Organizer or Admin makes, who
 * made it, to what and when, with a summary of the change. {@link #record} must run inside the
 * transaction of the change itself, so a change that fails or rolls back leaves no entry and a
 * change that commits always has one. The table only ever accepts inserts.
 */
@Component
public class AuditLog {

    private final JdbcClient jdbc;
    private final Clock clock;

    AuditLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Records that {@code actor} made the change {@code action} to {@code target} {@code targetId}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long actor, AuditAction action, AuditTarget target, long targetId, String summary) {
        jdbc.sql("""
                        insert into audit_entry (actor_id, action, target_type, target_id, summary, created_at)
                        values (?, ?, ?, ?, ?, ?)""")
                .params(actor, action.name(), target.name(), targetId, summary, Timestamp.from(clock.instant()))
                .update();
    }
}

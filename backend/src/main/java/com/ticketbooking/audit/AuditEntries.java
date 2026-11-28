package com.ticketbooking.audit;

import com.ticketbooking.audit.AuditEntryPage.Actor;
import com.ticketbooking.audit.AuditEntryPage.AuditEntryView;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads Audit Entries for Admins (ADR 0006): all of them, newest first, optionally by actor and action. */
@Component
class AuditEntries {

    private static final String MATCHING = """
            from audit_entry ae
            join account a on a.id = ae.actor_id
            where (cast(:actor as bigint) is null or ae.actor_id = :actor)
              and (cast(:action as text) is null or ae.action = :action)""";

    private final JdbcClient jdbc;

    AuditEntries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Page {@code page} (from 0) of at most {@code size} entries; {@code actor} and {@code action} may be null. */
    AuditEntryPage page(Long actor, AuditAction action, int page, int size) {
        String actionName = action == null ? null : action.name();
        long total = jdbc.sql("select count(*) " + MATCHING)
                .param("actor", actor).param("action", actionName)
                .query(Long.class).single();
        List<AuditEntryView> items = jdbc.sql("""
                        select ae.id, ae.action, ae.target_type, ae.target_id, ae.summary, ae.created_at,
                               a.id as actor_id, a.email as actor_email, a.full_name as actor_full_name,
                               a.role as actor_role
                        """ + MATCHING + """

                        order by ae.created_at desc, ae.id desc
                        limit :size offset :offset""")
                .param("actor", actor).param("action", actionName)
                .param("size", size).param("offset", (long) page * size)
                .query((rs, row) -> new AuditEntryView(rs.getLong("id"),
                        new Actor(rs.getLong("actor_id"), rs.getString("actor_email"), rs.getString("actor_full_name"),
                                rs.getString("actor_role")),
                        AuditAction.valueOf(rs.getString("action")), AuditTarget.valueOf(rs.getString("target_type")),
                        rs.getLong("target_id"), rs.getString("summary"), rs.getTimestamp("created_at").toInstant()))
                .list();
        return new AuditEntryPage(items, page, size, total, (total + size - 1) / size);
    }
}

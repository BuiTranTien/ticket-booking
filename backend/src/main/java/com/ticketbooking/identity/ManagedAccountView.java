package com.ticketbooking.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** An Account as an Admin manages it: who it is, its Role, and whether it is locked. */
record ManagedAccountView(long id, String email, String fullName, Role role, Instant createdAt, boolean locked,
                          Instant lockedAt) {

    private static final String SELECT = "select id, email, full_name, role, created_at, locked_at from account";

    /** Every Account, in creation order. */
    static List<ManagedAccountView> all(JdbcClient jdbc) {
        return jdbc.sql(SELECT + " order by id").query((rs, row) -> of(rs)).list();
    }

    static Optional<ManagedAccountView> find(JdbcClient jdbc, long account) {
        return jdbc.sql(SELECT + " where id = ?").param(account).query((rs, row) -> of(rs)).optional();
    }

    private static ManagedAccountView of(ResultSet rs) throws SQLException {
        Timestamp lockedAt = rs.getTimestamp("locked_at");
        return new ManagedAccountView(rs.getLong("id"), rs.getString("email"), rs.getString("full_name"),
                Role.valueOf(rs.getString("role")), rs.getTimestamp("created_at").toInstant(), lockedAt != null,
                lockedAt == null ? null : lockedAt.toInstant());
    }
}

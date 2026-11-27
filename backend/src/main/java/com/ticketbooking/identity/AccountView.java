package com.ticketbooking.identity;

import org.springframework.jdbc.core.simple.JdbcClient;

/** The signed-in Account as the browser app shows it. */
record AccountView(String email, String fullName, Role role) {

    static AccountView of(JdbcClient jdbc, long account) {
        return jdbc.sql("select email, full_name, role from account where id = ?")
                .param(account)
                .query((rs, row) -> new AccountView(rs.getString("email"), rs.getString("full_name"),
                        Role.valueOf(rs.getString("role"))))
                .single();
    }
}

package com.ticketbooking.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Admin dashboard (ADR 0006), open only to Admins. Admins oversee sales; they never book. */
@RestController
@RequestMapping("/api/admin")
@SecurityRequirement(name = "bearer")
class AdminDashboardController {

    private final AdminDashboardQueries queries;

    AdminDashboardController(AdminDashboardQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/dashboard")
    @Operation(summary = "Orders by status (Expired from the deadline on), revenue across Paid Orders, tickets sold "
            + "per Show, Accounts by Role and the number of Order Confirmations marked Failed")
    AdminDashboard dashboard() {
        return queries.dashboard();
    }
}

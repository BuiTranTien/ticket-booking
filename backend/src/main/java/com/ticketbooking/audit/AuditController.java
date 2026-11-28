package com.ticketbooking.audit;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The audit log (ADR 0006), open only to Admins under {@code /api/admin}. */
@RestController
@RequestMapping("/api/admin/audit-entries")
@SecurityRequirement(name = "bearer")
class AuditController {

    static final int MAX_PAGE_SIZE = 100;

    private final AuditEntries entries;

    AuditController(AuditEntries entries) {
        this.entries = entries;
    }

    @GetMapping
    @Operation(summary = "A page of every Audit Entry, Organizers' and Admins', newest first, optionally only one "
            + "actor's or one action's")
    AuditEntryPage list(@Parameter(description = "Only entries by this Account")
                        @RequestParam(required = false) Long actorId,
                        @Parameter(description = "Only entries of this action")
                        @RequestParam(required = false) AuditAction action,
                        @Parameter(description = "Page number, from 0")
                        @RequestParam(defaultValue = "0") @Min(0) int page,
                        @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return entries.page(actorId, action, page, size);
    }
}

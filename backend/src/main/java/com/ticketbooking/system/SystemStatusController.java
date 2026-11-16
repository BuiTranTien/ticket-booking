package com.ticketbooking.system;

import io.swagger.v3.oas.annotations.Operation;
import java.time.Clock;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reports that the application is up, its server time and the database it is connected to. */
@RestController
@RequestMapping("/api/system")
class SystemStatusController {

    private final Clock clock;
    private final JdbcClient jdbc;

    SystemStatusController(Clock clock, JdbcClient jdbc) {
        this.clock = clock;
        this.jdbc = jdbc;
    }

    @GetMapping("/status")
    @Operation(summary = "Server time by the application Clock and the connected database version")
    SystemStatus status() {
        String version = jdbc.sql("show server_version").query(String.class).single();
        return new SystemStatus(clock.instant(), "PostgreSQL " + version);
    }

    record SystemStatus(Instant serverTime, String database) {
    }
}

package com.ticketbooking.system;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.SqlInvariants;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The walking skeleton's sample case: HTTP in, the test Clock, and SQL to confirm what was read. */
@IntegrationTest
class SystemStatusTest {

    @Autowired
    ApiClient api;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SqlInvariants invariants;

    @Test
    void reports_server_time_from_the_application_clock_and_the_connected_database() {
        clock.set(Instant.parse("2031-06-15T12:30:00.123Z"));

        ApiResponse response = api.get("/api/system/status");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("serverTime").asString()).isEqualTo("2031-06-15T12:30:00.123Z");
        String databaseVersion = jdbc.sql("show server_version").query(String.class).single();
        assertThat(response.body().get("database").asString()).isEqualTo("PostgreSQL " + databaseVersion);
        invariants.assertSatisfied();
    }
}

package com.ticketbooking.support;

import com.ticketbooking.seed.SeedRunner;
import org.flywaydb.core.Flyway;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Beans shared by every {@link IntegrationTest}: real PostgreSQL, the test Clock and helpers. */
@TestConfiguration(proxyBeanMethods = false)
class IntegrationTestConfiguration {

    static final String POSTGRES_IMAGE = "postgres:18-alpine";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }

    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock();
    }

    @Bean
    FreshDatabase freshDatabase(Flyway flyway, SeedRunner seedRunner, MutableClock clock) {
        return new FreshDatabase(flyway, seedRunner, clock);
    }

    @Bean
    SqlInvariants sqlInvariants(JdbcClient jdbc, MutableClock clock) {
        return new SqlInvariants(jdbc, clock);
    }

    @Bean
    Race race(FreshDatabase freshDatabase, SqlInvariants invariants) {
        return new Race(freshDatabase, invariants);
    }

    @Bean
    ApiClient apiClient(Environment environment) {
        return new ApiClient(environment);
    }

    @Bean
    TestCustomers testCustomers(JdbcClient jdbc, ApiClient api, PasswordEncoder passwords) {
        return new TestCustomers(jdbc, api, passwords);
    }
}

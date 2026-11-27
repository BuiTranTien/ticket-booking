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
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Beans shared by every {@link IntegrationTest}: real PostgreSQL and Mailpit, the test Clock and helpers. */
@TestConfiguration(proxyBeanMethods = false)
class IntegrationTestConfiguration {

    static final String POSTGRES_IMAGE = "postgres:18-alpine";

    /** The same Mailpit as in Docker Compose. */
    static final String MAILPIT_IMAGE = "axllent/mailpit:v1.32.0";
    private static final int MAILPIT_SMTP_PORT = 1025;
    private static final int MAILPIT_HTTP_PORT = 8025;

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }

    /** A real SMTP server; the application sends its mail here and {@link Mailbox} reads it. */
    @Bean
    GenericContainer<?> mailpit() {
        return new GenericContainer<>(MAILPIT_IMAGE)
                .withExposedPorts(MAILPIT_SMTP_PORT, MAILPIT_HTTP_PORT)
                .waitingFor(Wait.forHttp("/livez").forPort(MAILPIT_HTTP_PORT));
    }

    @Bean
    DynamicPropertyRegistrar mailpitProperties(GenericContainer<?> mailpit) {
        return registry -> {
            registry.add("spring.mail.host", mailpit::getHost);
            registry.add("spring.mail.port", () -> mailpit.getMappedPort(MAILPIT_SMTP_PORT));
        };
    }

    @Bean
    Mailbox mailbox(GenericContainer<?> mailpit) {
        return new Mailbox("http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(MAILPIT_HTTP_PORT));
    }

    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock();
    }

    @Bean
    FreshDatabase freshDatabase(Flyway flyway, SeedRunner seedRunner, MutableClock clock, Mailbox mailbox) {
        return new FreshDatabase(flyway, seedRunner, clock, mailbox);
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

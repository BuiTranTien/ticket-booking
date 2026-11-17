package com.ticketbooking.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * An integration test against the running application over HTTP on a random port, backed by a
 * real PostgreSQL in Testcontainers. Each class starts from a freshly seeded schema with the
 * {@link MutableClock} at its default instant. Inject {@link ApiClient}, {@link MutableClock},
 * {@link TestCustomers}, {@link SqlInvariants}, {@link FreshDatabase} or a {@code JdbcClient} for
 * direct SQL assertions.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.flyway.clean-disabled=false")
@Import(IntegrationTestConfiguration.class)
@ExtendWith(FreshDatabaseExtension.class)
public @interface IntegrationTest {
}

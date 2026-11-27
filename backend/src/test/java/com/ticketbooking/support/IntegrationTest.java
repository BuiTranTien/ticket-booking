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
 * real PostgreSQL and a real SMTP server (Mailpit) in Testcontainers. Each class starts from a
 * freshly seeded schema with the {@link MutableClock} at its default instant and an empty
 * {@link Mailbox}. Inject {@link ApiClient}, {@link MutableClock}, {@link TestCustomers},
 * {@link SqlInvariants}, {@link FreshDatabase}, {@link Mailbox} or a {@code JdbcClient} for direct
 * SQL assertions.
 *
 * <p>The background Order Confirmation sender is not scheduled, so a test decides when the outbox
 * is delivered by calling it; {@code confirmation.OrderConfirmationScheduleTest} proves the schedule.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.flyway.clean-disabled=false", "ticket-booking.order-confirmation.schedule.enabled=false"})
@Import(IntegrationTestConfiguration.class)
@ExtendWith(FreshDatabaseExtension.class)
public @interface IntegrationTest {
}

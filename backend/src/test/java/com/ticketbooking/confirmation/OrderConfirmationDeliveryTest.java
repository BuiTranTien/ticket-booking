package com.ticketbooking.confirmation;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.Mailbox;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivering the Order Confirmation outbox (ADR 0008): the background sender reads only committed
 * rows, and a mail server that cannot be reached never touches the payment. A failed send is
 * retried with growing delays by the Clock, then the row is marked Failed after five attempts and
 * never sent again.
 */
@IntegrationTest
class OrderConfirmationDeliveryTest {

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    Mailbox mailbox;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    OrderConfirmations confirmations;

    @Autowired
    OrderConfirmationEmail email;

    /** The application's sender, delivering to Mailpit. */
    @Autowired
    OrderConfirmationSender sender;

    /** The same sender, but its mail server cannot be reached. */
    OrderConfirmationSender unreachable;

    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        show = jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(EVENT_1, VENUE_A).query(Long.class).single();
        unreachable = new OrderConfirmationSender(jdbc, transaction, clock, unreachableMailServer(), email,
                Duration.ofMinutes(1));
    }

    @Test
    void an_unreachable_mail_server_leaves_the_order_paid_and_the_row_is_retried_with_growing_delays_until_failed() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = paidOrder(customer, "A1");

        unreachable.sendDue();

        assertThat(customer.get("/api/orders/" + order).body().get("status").asString()).isEqualTo("PAID");
        assertThat(storedConfirmation(order)).isEqualTo("PENDING 1 2030-01-01T09:01:00Z");
        assertThat(lastError(order)).isNotBlank();

        unreachable.sendDue();
        clock.set(Instant.parse("2030-01-01T09:01:00Z").minusMillis(1));
        unreachable.sendDue();
        assertThat(storedConfirmation(order)).as("not retried before it is due").isEqualTo("PENDING 1 2030-01-01T09:01:00Z");

        clock.set(Instant.parse("2030-01-01T09:01:00Z"));
        unreachable.sendDue();
        assertThat(storedConfirmation(order)).isEqualTo("PENDING 2 2030-01-01T09:03:00Z");

        clock.set(Instant.parse("2030-01-01T09:03:00Z"));
        unreachable.sendDue();
        assertThat(storedConfirmation(order)).isEqualTo("PENDING 3 2030-01-01T09:07:00Z");

        clock.set(Instant.parse("2030-01-01T09:07:00Z"));
        unreachable.sendDue();
        assertThat(storedConfirmation(order)).isEqualTo("PENDING 4 2030-01-01T09:15:00Z");

        clock.set(Instant.parse("2030-01-01T09:15:00Z"));
        unreachable.sendDue();
        assertThat(storedConfirmation(order)).as("the fifth attempt").startsWith("FAILED 5 ");

        clock.advance(Duration.ofDays(1));
        unreachable.sendDue();
        sender.sendDue();
        assertThat(storedConfirmation(order)).as("there is no resend").startsWith("FAILED 5 ");
        assertThat(mailbox.messages()).isEmpty();
        // A day later the first access token has expired, so sign in again to look.
        assertThat(customers.signIn(CUSTOMER_1).get("/api/orders/" + order).body().get("status").asString())
                .isEqualTo("PAID");
    }

    @Test
    void a_send_that_failed_is_delivered_by_a_retry_once_the_mail_server_is_back() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = paidOrder(customer, "A1");
        unreachable.sendDue();

        clock.advance(Duration.ofMinutes(1));
        sender.sendDue();

        assertThat(storedConfirmation(order)).startsWith("SENT 2 ");
        assertThat(mailbox.messages()).singleElement()
                .satisfies(message -> assertThat(message.to()).containsExactly(CUSTOMER_1.email()));
    }

    @Test
    void a_confirmation_that_cannot_be_written_counts_as_a_failed_attempt_and_never_holds_up_the_others() {
        long stuck = paidOrder(customers.signIn(CUSTOMER_1), "A1");
        // Venue A's time zone is corrupted after the payment, so its Order Confirmation cannot be
        // written; the Order at Venue B is unaffected.
        jdbc.sql("update venue set time_zone = 'Not/A_Zone' where name = ?").param(VENUE_A).update();
        show = jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(EVENT_1, VENUE_B).query(Long.class).single();
        long other = paidOrder(customers.signIn(CUSTOMER_2), "A1");

        sender.sendDue();

        assertThat(storedConfirmation(stuck)).isEqualTo("PENDING 1 2030-01-01T09:01:00Z");
        assertThat(lastError(stuck)).contains("Not/A_Zone");
        assertThat(storedConfirmation(other)).startsWith("SENT 1 ");
        assertThat(mailbox.messages()).singleElement()
                .satisfies(message -> assertThat(message.to()).containsExactly(CUSTOMER_2.email()));
    }

    @Test
    void the_sender_never_reads_a_row_that_is_not_committed_and_a_rolled_back_row_is_never_sent() throws Exception {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = pendingOrder(customer, "A1");
        CountDownLatch queued = new CountDownLatch(1);
        CountDownLatch sent = new CountDownLatch(1);

        // Another transaction queues the Order's confirmation and holds it uncommitted while the
        // sender runs, then rolls back.
        CompletableFuture<Void> uncommitted = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
            confirmations.queue(order, clock.instant());
            queued.countDown();
            await(sent);
            status.setRollbackOnly();
        }));
        assertThat(queued.await(10, TimeUnit.SECONDS)).isTrue();
        sender.sendDue();
        sent.countDown();
        uncommitted.get(10, TimeUnit.SECONDS);
        sender.sendDue();

        assertThat(mailbox.messages()).isEmpty();
        assertThat(jdbc.sql("select count(*) from order_confirmation_outbox").query(Long.class).single()).isZero();
    }

    // --- helpers -------------------------------------------------------------------------------

    /** The Order's outbox row as "status attempts next_attempt_at". */
    private String storedConfirmation(long order) {
        return jdbc.sql("select status, attempts, next_attempt_at from order_confirmation_outbox where order_id = ?")
                .param(order)
                .query((rs, row) -> rs.getString("status") + " " + rs.getInt("attempts") + " "
                        + rs.getTimestamp("next_attempt_at").toInstant())
                .single();
    }

    private String lastError(long order) {
        return jdbc.sql("select last_error from order_confirmation_outbox where order_id = ?")
                .param(order).query(String.class).single();
    }

    /** An SMTP client pointed at a local port nothing listens on, so every send fails to connect. */
    private static JavaMailSenderImpl unreachableMailServer() {
        JavaMailSenderImpl mail = new JavaMailSenderImpl();
        mail.setHost("localhost");
        try (ServerSocket socket = new ServerSocket(0)) {
            mail.setPort(socket.getLocalPort());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Properties properties = new Properties();
        properties.put("mail.smtp.connectiontimeout", "2000");
        properties.put("mail.smtp.timeout", "2000");
        mail.setJavaMailProperties(properties);
        return mail;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A Paid Order for these seats of Event 1 at Venue A, paid at the Clock's current time. */
    private long paidOrder(BrowserSession customer, String... labels) {
        long order = pendingOrder(customer, labels);
        ApiResponse attempt = customer.post("/api/orders/" + order + "/payment-attempts", null);
        ApiResponse paid = customer.post("/api/payment-attempts/" + attempt.body().get("id").asLong() + "/confirm",
                Map.of("outcome", "SUCCESS"));
        assertThat(paid.status()).as("paying").isEqualTo(200);
        return order;
    }

    private long pendingOrder(BrowserSession customer, String... labels) {
        ApiResponse hold = customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(),
                "showSeatIds", List.of(labels).stream().map(this::showSeatId).toList()));
        assertThat(hold.status()).as("acquiring %s", List.of(labels)).isEqualTo(201);
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.body().get("id").asLong(), "revision", hold.body().get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        return order.body().get("id").asLong();
    }

    private long showSeatId(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.label = ?""")
                .params(show, label).query(Long.class).single();
    }
}

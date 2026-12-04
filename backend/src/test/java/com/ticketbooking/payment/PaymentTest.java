package com.ticketbooking.payment;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.OwnershipIsolation;
import com.ticketbooking.support.Responses;
import com.ticketbooking.support.SqlInvariants;
import com.ticketbooking.support.TestCustomers;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Paying a Pending Order over HTTP (ADR 0005): a Payment Attempt for the Order's full locked
 * total, confirmed with success on the mock gateway, makes the Order Paid, its ShowSeats Sold and
 * issues one Ticket per ShowSeat.
 */
@IntegrationTest
class PaymentTest {

    /** The deadline of every Hold acquired at the default instant of the test Clock. */
    private static final String DEADLINE = Bookings.DEFAULT_DEADLINE.toString();

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    SqlInvariants invariants;

    @Autowired
    JdbcClient jdbc;

    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        show = showId(EVENT_1, VENUE_A);
    }

    @Test
    void a_payment_attempt_is_created_for_the_pending_orders_full_locked_total() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "C3");
        clock.advance(Duration.ofMinutes(1));

        ApiResponse response = startPayment(customer, order);

        assertThat(response.status()).isEqualTo(201);
        JsonNode attempt = response.body();
        long id = attempt.get("id").asLong();
        assertThat(response.headers().firstValue("Location")).hasValue("/api/payment-attempts/" + id);
        assertThat(attempt.get("status").asString()).isEqualTo("OPEN");
        assertThat(attempt.get("amount").asLong()).isEqualTo(400_000);
        assertThat(attempt.get("order").get("id").asLong()).isEqualTo(order);
        assertThat(attempt.get("order").get("status").asString()).isEqualTo("PENDING");
        assertThat(attempt.get("order").get("deadline").asString()).as("paying never extends the deadline")
                .isEqualTo(DEADLINE);
        assertThat(attempt.get("tickets").isEmpty()).isTrue();

        assertThat(storedAttempts(order)).containsExactly("OPEN 400000");
        assertThat(storedOrder(order)).isEqualTo("PENDING");
    }

    @Test
    void starting_to_pay_while_an_attempt_is_open_returns_the_open_attempt() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        BrowserSession otherTab = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1");
        long attempt = startPayment(customer, order).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(1));

        for (ApiResponse again : List.of(startPayment(customer, order), startPayment(otherTab, order))) {
            assertThat(again.status()).isEqualTo(200);
            assertThat(again.body().get("id").asLong()).isEqualTo(attempt);
            assertThat(again.body().get("status").asString()).isEqualTo("OPEN");
            assertThat(again.body().get("order").get("serverTime").asString()).isEqualTo("2030-01-01T09:01:00Z");
        }
        assertThat(storedAttempts(order)).as("at most one open attempt per Order").containsExactly("OPEN 250000");
    }

    @Test
    void an_attempt_can_be_started_only_while_the_order_is_pending_and_before_its_deadline() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long cancelled = order(customer, "A1");
        customer.post("/api/orders/" + cancelled + "/cancel", null);

        ApiResponse afterCancelling = startPayment(customer, cancelled);

        assertThat(afterCancelling.status()).isEqualTo(409);
        assertThat(afterCancelling.body().get("reason").asString()).isEqualTo("ORDER_NOT_PENDING");
        assertThat(afterCancelling.body().get("message").asString())
                .isEqualTo("This Order was cancelled, so it can no longer be paid.");
        assertThat(afterCancelling.body().get("order").get("id").asLong()).isEqualTo(cancelled);
        assertThat(afterCancelling.body().get("order").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(storedAttempts(cancelled)).isEmpty();

        long expiring = order(customer, "A2");
        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        assertThat(startPayment(customer, expiring).status()).as("1 ms before the deadline").isEqualTo(201);

        clock.set(Instant.parse(DEADLINE));
        ApiResponse atTheDeadline = startPayment(customer, expiring);

        assertThat(atTheDeadline.status()).as("even with an attempt open").isEqualTo(409);
        assertThat(atTheDeadline.body().get("reason").asString()).isEqualTo("ORDER_NOT_PENDING");
        assertThat(atTheDeadline.body().get("message").asString())
                .isEqualTo("This Order expired at its deadline, so it can no longer be paid.");
        assertThat(atTheDeadline.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(storedAttempts(expiring)).containsExactly("OPEN 250000");
    }

    @Test
    void paying_another_customers_order_is_the_same_not_found_as_an_unknown_order() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long order = order(owner, "A1");

        ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(this::startPayment, owner, other, order, order + 1000);

        assertThat(own.status()).isEqualTo(201);
        assertThat(storedAttempts(order)).as("only the owner's request created an attempt").containsExactly("OPEN 250000");
    }

    @Test
    void confirming_success_in_time_pays_the_order_sells_its_seats_and_issues_one_ticket_per_show_seat() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode hold = hold(customer, "A1", "A2", "C3");
        long order = checkout(customer, hold);
        long attempt = startPayment(customer, order).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(2));

        ApiResponse response = confirm(customer, attempt, "SUCCESS");

        assertThat(response.status()).isEqualTo(200);
        JsonNode paid = response.body();
        assertThat(paid.get("id").asLong()).isEqualTo(attempt);
        assertThat(paid.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(paid.get("amount").asLong()).isEqualTo(650_000);
        assertThat(paid.get("order").get("status").asString()).isEqualTo("PAID");
        JsonNode tickets = paid.get("tickets");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("seatLabel").asString()))
                .containsExactly("A1", "A2", "C3");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("category").asString()))
                .containsExactly("PREMIUM", "PREMIUM", "STANDARD");
        assertThat(tickets.valueStream().map(ticket -> ticket.get("showSeatId").asLong()))
                .containsExactlyElementsOf(showSeatIds("A1", "A2", "C3"));
        assertThat(tickets.valueStream().map(ticket -> ticket.get("reference").asString()))
                .allMatch(reference -> reference.matches("[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}"))
                .doesNotHaveDuplicates();
        assertThat(tickets.valueStream()).as("a list never carries the secret Ticket code")
                .allMatch(ticket -> !ticket.has("code"));

        assertThat(storedAttempts(order)).containsExactly("SUCCEEDED 650000");
        assertThat(storedOrder(order)).isEqualTo("PAID");
        assertThat(soldSeats()).containsExactly("A1", "A2", "C3");
        List<String> codes = jdbc.sql("""
                        select t.code from ticket t join show_seat ss on ss.id = t.show_seat_id
                        join seat st on st.id = ss.seat_id where t.order_id = ? order by st.row_label, st.seat_number""")
                .param(order).query(String.class).list();
        assertThat(codes).hasSize(3).doesNotHaveDuplicates()
                .allMatch(code -> code.matches("[A-Za-z0-9_-]{43}"), "256 random bits, base64url");
        assertThat(jdbc.sql("select reference from ticket where order_id = ? order by id").param(order)
                .query(String.class).list())
                .containsExactlyElementsOf(tickets.valueStream().map(ticket -> ticket.get("reference").asString()).toList());
        invariants.assertSatisfied();

        ApiResponse consumed = customer.get("/api/holds/" + hold.get("id").asLong());
        assertThat(consumed.body().get("status").asString()).as("the Hold lives on only as its Order")
                .isEqualTo("CHECKED_OUT");
        assertThat(customer.get("/api/holds/current").status()).isEqualTo(204);
        assertThat(customer.get("/api/orders/current").status()).as("the reservation slot is free").isEqualTo(204);
        assertThat(acquire(customer, "A5").status()).isEqualTo(201);

        clock.set(Instant.parse(DEADLINE).plus(Duration.ofDays(1)));
        assertThat(customer.refresh().status()).isEqualTo(200);
        assertThat(available("A1", "A2", "C3")).as("Sold for good").containsExactly(false, false, false);
        assertThat(acquire(customers.signIn(CUSTOMER_2), "A1").status()).isEqualTo(409);
        assertThat(customer.get("/api/orders/" + order).body().get("status").asString()).isEqualTo("PAID");
        assertThat(jdbc.sql("select code from ticket where order_id = ?").param(order).query(String.class).list())
                .as("the Ticket codes never change").containsExactlyInAnyOrderElementsOf(codes);
        invariants.assertSatisfied();
    }

    @Test
    void a_success_for_an_order_that_is_no_longer_pending_is_rejected_and_issues_nothing() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long cancelled = order(customer, "A1");
        long attempt = startPayment(customer, cancelled).body().get("id").asLong();
        customer.post("/api/orders/" + cancelled + "/cancel", null);

        ApiResponse rejected = confirm(customer, attempt, "SUCCESS");

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("This Order was cancelled, so it can no longer be paid.");
        assertThat(rejected.body().get("order").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(rejected.body().get("attempt").get("status").asString()).isEqualTo("REJECTED");
        assertThat(storedAttempts(cancelled)).containsExactly("REJECTED 250000");
        assertThat(storedOrder(cancelled)).isEqualTo("CANCELLED");

        long expired = order(customer, "A2");
        long late = startPayment(customer, expired).body().get("id").asLong();
        clock.set(Instant.parse(DEADLINE));

        ApiResponse afterTheDeadline = confirm(customer, late, "SUCCESS");

        assertThat(afterTheDeadline.status()).isEqualTo(409);
        assertThat(afterTheDeadline.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(afterTheDeadline.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(storedAttempts(expired)).containsExactly("REJECTED 250000");
        assertThat(soldSeats()).isEmpty();
        assertThat(jdbc.sql("select count(*) from ticket").query(Long.class).single()).isZero();
        invariants.assertSatisfied();
    }

    @Test
    void k03_cancelling_a_pending_order_closes_its_open_attempt_as_rejected_so_a_later_success_is_rejected() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long failed = startPayment(customer, order).body().get("id").asLong();
        confirm(customer, failed, "FAILURE");
        long open = startPayment(customer, order).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(1));

        ApiResponse cancelled = customer.post("/api/orders/" + order + "/cancel", null);

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(storedAttempts(order)).as("a settled attempt never changes; the open one is closed")
                .containsExactly("FAILED 500000", "REJECTED 500000");
        assertThat(jdbc.sql("select settled_at from payment_attempt where id = ?").param(open)
                .query(Timestamp.class).single().toInstant())
                .isEqualTo(Instant.parse("2030-01-01T09:01:00Z"));
        ApiResponse closed = customer.get("/api/payment-attempts/" + open);
        assertThat(closed.body().get("status").asString()).isEqualTo("REJECTED");
        assertThat(closed.body().get("order").get("status").asString()).isEqualTo("CANCELLED");

        ApiResponse lateSuccess = confirm(customer, open, "SUCCESS");

        assertThat(lateSuccess.status()).isEqualTo(409);
        assertThat(lateSuccess.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(lateSuccess.body().get("message").asString())
                .isEqualTo("This Order was cancelled, so it can no longer be paid.");
        assertThat(lateSuccess.body().get("order").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(lateSuccess.body().get("attempt").get("status").asString()).isEqualTo("REJECTED");
        assertThat(storedAttempts(order)).containsExactly("FAILED 500000", "REJECTED 500000");
        assertThat(storedOrder(order)).isEqualTo("CANCELLED");
        assertThat(soldSeats()).isEmpty();
        assertThat(jdbc.sql("select count(*) from ticket").query(Long.class).single()).isZero();
        assertThat(available("A1", "A2")).as("released at once").containsExactly(true, true);
        invariants.assertSatisfied();
    }

    @Test
    void k04_cancelling_a_paid_order_is_rejected_and_changes_nothing() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long attempt = startPayment(customer, order).body().get("id").asLong();
        assertThat(confirm(customer, attempt, "SUCCESS").status()).isEqualTo(200);
        List<String> codes = jdbc.sql("select code from ticket where order_id = ? order by id").param(order).query(String.class).list();

        ApiResponse rejected = customer.post("/api/orders/" + order + "/cancel", null);

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("ORDER_PAID");
        assertThat(rejected.body().get("message").asString())
                .isEqualTo("This Order has already been paid, so it can no longer be cancelled.");
        assertThat(rejected.body().get("order").get("id").asLong()).isEqualTo(order);
        assertThat(rejected.body().get("order").get("status").asString()).isEqualTo("PAID");
        assertThat(storedOrder(order)).isEqualTo("PAID");
        assertThat(storedAttempts(order)).containsExactly("SUCCEEDED 500000");
        assertThat(soldSeats()).containsExactly("A1", "A2");
        assertThat(jdbc.sql("select code from ticket where order_id = ? order by id").param(order)
                .query(String.class).list()).isEqualTo(codes);

        clock.set(Instant.parse(DEADLINE).plus(Duration.ofDays(1)));
        assertThat(customer.refresh().status()).isEqualTo(200);
        assertThat(customer.post("/api/orders/" + order + "/cancel", null).status()).as("long after the deadline too")
                .isEqualTo(409);
        assertThat(storedOrder(order)).isEqualTo("PAID");
        invariants.assertSatisfied();
    }

    @Test
    void e02_a_success_after_the_deadline_is_rejected_and_never_revives_the_order() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long attempt = startPayment(customer, order).body().get("id").asLong();
        clock.set(Instant.parse(DEADLINE).plus(Duration.ofMinutes(2)));
        assertThat(customer.refresh().status()).as("past the 15-minute access token").isEqualTo(200);

        ApiResponse late = confirm(customer, attempt, "SUCCESS");

        assertThat(late.status()).isEqualTo(409);
        assertThat(late.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(late.body().get("message").asString())
                .isEqualTo("This Order expired at its deadline, so it can no longer be paid.");
        assertThat(late.body().get("order").get("id").asLong()).isEqualTo(order);
        assertThat(late.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(late.body().get("order").get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(late.body().get("order").get("serverTime").asString()).isEqualTo(Instant.parse(DEADLINE).plus(Duration.ofMinutes(2)).toString());
        assertThat(late.body().get("attempt").get("status").asString()).isEqualTo("REJECTED");
        assertThat(late.body().get("attempt").get("tickets").isEmpty()).isTrue();
        assertThat(storedAttempts(order)).containsExactly("REJECTED 500000");
        assertThat(jdbc.sql("select count(*) from ticket").query(Long.class).single()).isZero();
        assertThat(soldSeats()).isEmpty();
        assertThat(available("A1", "A2")).as("the seats are free though nobody claimed them")
                .containsExactly(true, true);

        assertThat(confirm(customer, attempt, "SUCCESS").body().get("reason").asString()).as("repeated")
                .isEqualTo("PAYMENT_REJECTED");
        ApiResponse newAttempt = startPayment(customer, order);
        assertThat(newAttempt.status()).as("no new attempt after the deadline").isEqualTo(409);
        assertThat(newAttempt.body().get("reason").asString()).isEqualTo("ORDER_NOT_PENDING");
        assertThat(newAttempt.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(customer.get("/api/orders/" + order).body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(customer.get("/api/orders/current").status()).isEqualTo(204);
        assertThat(storedAttempts(order)).containsExactly("REJECTED 500000");
        invariants.assertSatisfied();
    }

    @Test
    void e03_a_late_success_leaves_the_hold_another_customer_made_on_the_seats_at_the_deadline_intact() {
        BrowserSession late = customers.signIn(CUSTOMER_1);
        BrowserSession next = customers.signIn(CUSTOMER_2);
        long order = order(late, "A1", "A2");
        long attempt = startPayment(late, order).body().get("id").asLong();
        clock.set(Instant.parse(DEADLINE));
        JsonNode taken = hold(next, "A1", "A2");

        ApiResponse rejected = confirm(late, attempt, "SUCCESS");

        assertThat(rejected.status()).isEqualTo(409);
        assertThat(rejected.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(rejected.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(rejected.body().get("attempt").get("status").asString()).isEqualTo("REJECTED");
        JsonNode intact = next.get("/api/holds/" + taken.get("id").asLong()).body();
        assertThat(intact.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(intact.get("revision").asInt()).isEqualTo(taken.get("revision").asInt());
        assertThat(intact.get("deadline").asString()).as("a full Hold from the old deadline")
                .isEqualTo(Bookings.DEFAULT_DEADLINE.plus(Bookings.HOLD_DURATION).toString());
        assertThat(intact.get("seats").valueStream().map(seat -> seat.get("label").asString()))
                .containsExactly("A1", "A2");
        assertThat(soldSeats()).isEmpty();
        assertThat(jdbc.sql("select count(*) from ticket").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("""
                        select count(*) from hold_show_seat hs join hold h on h.id = hs.hold_id
                        where h.id = ? and h.status = 'ACTIVE'""")
                .param(taken.get("id").asLong()).query(Long.class).single()).isEqualTo(2);
        invariants.assertSatisfied();
    }

    @Test
    void e04_a_confirmation_1_ms_before_the_deadline_pays_and_one_exactly_at_it_is_rejected() {
        BrowserSession inTimeCustomer = customers.signIn(CUSTOMER_1);
        BrowserSession lateCustomer = customers.signIn(CUSTOMER_2);
        long paidInTime = order(inTimeCustomer, "A1");
        long tooLateToPay = order(lateCustomer, "A2");
        long inTime = startPayment(inTimeCustomer, paidInTime).body().get("id").asLong();
        long atTheDeadline = startPayment(lateCustomer, tooLateToPay).body().get("id").asLong();

        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        ApiResponse justInTime = confirm(inTimeCustomer, inTime, "SUCCESS");

        assertThat(justInTime.status()).isEqualTo(200);
        assertThat(justInTime.body().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(justInTime.body().get("order").get("status").asString()).isEqualTo("PAID");
        assertThat(justInTime.body().get("tickets").size()).isEqualTo(1);

        clock.set(Instant.parse(DEADLINE));
        ApiResponse tooLate = confirm(lateCustomer, atTheDeadline, "SUCCESS");

        assertThat(tooLate.status()).isEqualTo(409);
        assertThat(tooLate.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(tooLate.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(storedAttempts(paidInTime)).containsExactly("SUCCEEDED 250000");
        assertThat(storedAttempts(tooLateToPay)).containsExactly("REJECTED 250000");
        assertThat(storedOrder(paidInTime)).isEqualTo("PAID");
        assertThat(soldSeats()).containsExactly("A1");
        invariants.assertSatisfied();
    }

    @Test
    void e06_a_failure_after_the_deadline_is_rejected_like_a_success() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1");
        long attempt = startPayment(customer, order).body().get("id").asLong();
        clock.set(Instant.parse(DEADLINE));

        ApiResponse lateFailure = confirm(customer, attempt, "FAILURE");

        assertThat(lateFailure.status()).isEqualTo(409);
        assertThat(lateFailure.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(lateFailure.body().get("message").asString())
                .isEqualTo("This Order expired at its deadline, so it can no longer be paid.");
        assertThat(lateFailure.body().get("order").get("status").asString()).isEqualTo("EXPIRED");
        assertThat(lateFailure.body().get("attempt").get("status").asString()).as("not recorded as a failure")
                .isEqualTo("REJECTED");
        assertThat(storedAttempts(order)).containsExactly("REJECTED 250000");

        ApiResponse thenSuccess = confirm(customer, attempt, "SUCCESS");

        assertThat(thenSuccess.status()).isEqualTo(409);
        assertThat(thenSuccess.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(customer.get("/api/orders/" + order).body().get("status").asString()).isEqualTo("EXPIRED");
        assertThat(soldSeats()).isEmpty();
        assertThat(jdbc.sql("select count(*) from ticket").query(Long.class).single()).isZero();
        invariants.assertSatisfied();
    }

    @Test
    void r01_confirming_the_recorded_outcome_again_returns_the_first_response_and_issues_no_second_ticket() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long failedAttempt = startPayment(customer, order).body().get("id").asLong();
        ApiResponse firstFailure = confirm(customer, failedAttempt, "FAILURE");
        assertThat(firstFailure.status()).isEqualTo(200);
        clock.advance(Duration.ofMinutes(1));

        assertSameResponseAsFirst(confirm(customer, failedAttempt, "FAILURE"), firstFailure, "repeated failure");

        assertThat(storedAttempts(order)).containsExactly("FAILED 500000");
        assertThat(storedOrder(order)).isEqualTo("PENDING");

        long paidAttempt = startPayment(customer, order).body().get("id").asLong();
        ApiResponse firstSuccess = confirm(customer, paidAttempt, "SUCCESS");
        assertThat(firstSuccess.status()).isEqualTo(200);
        assertThat(firstSuccess.body().get("tickets").size()).isEqualTo(2);
        List<String> issued = storedTickets(order);
        clock.advance(Duration.ofMinutes(1));

        assertSameResponseAsFirst(confirm(customer, paidAttempt, "SUCCESS"), firstSuccess, "repeated success");
        clock.advance(Duration.ofMinutes(1));
        assertSameResponseAsFirst(confirm(customer, paidAttempt, "SUCCESS"), firstSuccess, "repeated again");

        assertThat(storedTickets(order)).as("exactly one Ticket per ShowSeat, never reissued").isEqualTo(issued)
                .hasSize(2);
        assertThat(storedAttempts(order)).containsExactly("FAILED 500000", "SUCCEEDED 500000");
        assertThat(storedOrder(order)).isEqualTo("PAID");
        assertThat(soldSeats()).containsExactly("A1", "A2");
        assertThat(startPayment(customer, order).status()).as("a Paid Order is not paid again").isEqualTo(409);
        invariants.assertSatisfied();
    }

    @Test
    void r03_the_other_outcome_for_a_recorded_attempt_is_a_conflict_that_returns_the_recorded_result_and_changes_nothing() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long failedAttempt = startPayment(customer, order).body().get("id").asLong();
        JsonNode failed = confirm(customer, failedAttempt, "FAILURE").body();
        List<String> beforeSuccess = bookingState();

        JsonNode successAfterFailure = assertOutcomeConflict(confirm(customer, failedAttempt, "SUCCESS"), "FAILED");

        assertThat(successAfterFailure.get("message").asString())
                .isEqualTo("This payment has already been recorded as failed. Start a new payment to try again.");
        assertThat(successAfterFailure.get("attempt")).as("the recorded result").isEqualTo(failed);
        assertThat(successAfterFailure.get("order")).isEqualTo(failed.get("order"));
        assertThat(bookingState()).as("nothing changed").isEqualTo(beforeSuccess);
        assertThat(storedOrder(order)).isEqualTo("PENDING");
        assertThat(soldSeats()).isEmpty();

        long paidAttempt = startPayment(customer, order).body().get("id").asLong();
        JsonNode paid = confirm(customer, paidAttempt, "SUCCESS").body();
        List<String> beforeFailure = bookingState();

        JsonNode failureAfterSuccess = assertOutcomeConflict(confirm(customer, paidAttempt, "FAILURE"), "SUCCEEDED");

        assertThat(failureAfterSuccess.get("message").asString())
                .isEqualTo("This payment has already been recorded as succeeded.");
        assertThat(failureAfterSuccess.get("attempt")).as("the recorded result, with its Tickets").isEqualTo(paid);
        assertThat(failureAfterSuccess.get("order").get("status").asString()).isEqualTo("PAID");
        assertThat(bookingState()).as("nothing changed").isEqualTo(beforeFailure);
        assertThat(storedAttempts(order)).containsExactly("FAILED 500000", "SUCCEEDED 500000");
        assertThat(soldSeats()).containsExactly("A1", "A2");
        invariants.assertSatisfied();
    }

    @Test
    void r04_a_repeat_after_the_deadline_for_an_attempt_that_succeeded_still_reports_paid() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long attempt = startPayment(customer, order).body().get("id").asLong();
        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        ApiResponse paid = confirm(customer, attempt, "SUCCESS");
        assertThat(paid.body().get("status").asString()).isEqualTo("SUCCEEDED");
        List<String> paidState = bookingState();

        for (Instant late : List.of(Instant.parse(DEADLINE), Instant.parse(DEADLINE).plus(Duration.ofDays(1)))) {
            clock.set(late);
            assertThat(customer.refresh().status()).isEqualTo(200);

            ApiResponse repeat = confirm(customer, attempt, "SUCCESS");

            assertThat(repeat.body().get("order").get("status").asString()).as("the deadline is not re-checked at %s", late)
                    .isEqualTo("PAID");
            assertSameResponseAsFirst(repeat, paid, "repeat at " + late);

            JsonNode otherOutcome = assertOutcomeConflict(confirm(customer, attempt, "FAILURE"), "SUCCEEDED");

            assertThat(otherOutcome.get("order").get("status").asString()).as("the recorded result, not a late rejection")
                    .isEqualTo("PAID");
            assertThat(bookingState()).as("still Paid, nothing changed").isEqualTo(paidState);
            invariants.assertSatisfied();
        }
    }

    @Test
    void r05_a_fault_while_issuing_tickets_commits_nothing_of_the_successful_confirmation() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        JsonNode hold = hold(customer, "A1", "A2", "C3");
        long order = checkout(customer, hold);
        long attempt = startPayment(customer, order).body().get("id").asLong();
        JsonNode heldBefore = customer.get("/api/holds/" + hold.get("id").asLong()).body();
        List<String> beforeFault = bookingState();

        // The fault strikes between the Order's first and second Ticket, so part of the success
        // has already been written in the transaction when it fails.
        failTicketIssuanceAfterTheFirstTicket();
        ApiResponse faulted;
        try {
            faulted = confirm(customer, attempt, "SUCCESS");
        } finally {
            jdbc.sql("drop function inject_ticket_fault() cascade").update();
        }

        assertThat(faulted.status()).isEqualTo(500);
        assertThat(bookingState()).as("nothing was committed").isEqualTo(beforeFault);
        assertThat(storedOrder(order)).isEqualTo("PENDING");
        assertThat(soldSeats()).isEmpty();
        assertThat(storedTickets(order)).isEmpty();
        assertThat(storedAttempts(order)).containsExactly("OPEN 650000");
        assertThat(customer.get("/api/holds/" + hold.get("id").asLong()).body()).as("the Hold is intact")
                .isEqualTo(heldBefore);
        JsonNode open = customer.get("/api/payment-attempts/" + attempt).body();
        assertThat(open.get("status").asString()).isEqualTo("OPEN");
        assertThat(open.get("order").get("status").asString()).isEqualTo("PENDING");
        assertThat(available("A1", "A2", "C3")).as("still reserved by the Order").containsExactly(false, false, false);
        invariants.assertSatisfied();

        ApiResponse retried = confirm(customer, attempt, "SUCCESS");

        assertThat(retried.status()).as("the attempt is still open, so the gateway can confirm it again").isEqualTo(200);
        assertThat(retried.body().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(retried.body().get("tickets").valueStream().map(ticket -> ticket.get("seatLabel").asString()))
                .containsExactly("A1", "A2", "C3");
        assertThat(storedOrder(order)).isEqualTo("PAID");
        assertThat(soldSeats()).containsExactly("A1", "A2", "C3");
        invariants.assertSatisfied();
    }

    @Test
    void a_failure_settles_only_the_attempt_and_leaves_the_order_pending() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1");
        long attempt = startPayment(customer, order).body().get("id").asLong();

        ApiResponse failed = confirm(customer, attempt, "FAILURE");

        assertThat(failed.status()).isEqualTo(200);
        assertThat(failed.body().get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.body().get("order").get("status").asString()).isEqualTo("PENDING");
        assertThat(failed.body().get("order").get("deadline").asString()).isEqualTo(DEADLINE);
        assertThat(failed.body().get("tickets").isEmpty()).isTrue();
        assertThat(storedAttempts(order)).containsExactly("FAILED 250000");
        assertThat(storedOrder(order)).isEqualTo("PENDING");
        assertThat(soldSeats()).isEmpty();
        assertThat(startPayment(customer, order).status()).as("a new attempt").isEqualTo(201);
        invariants.assertSatisfied();
    }

    @Test
    void r06_after_failures_the_order_stays_pending_with_its_countdown_and_a_retry_that_succeeds_pays_it() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "C3");
        List<Long> failed = new ArrayList<>();
        for (int minute = 1; minute <= 3; minute++) {
            clock.advance(Duration.ofMinutes(1));
            ApiResponse retry = startPayment(customer, order);
            assertThat(retry.status()).as("retry %d is a new attempt", minute).isEqualTo(201);
            long attempt = retry.body().get("id").asLong();
            assertThat(failed).doesNotContain(attempt);
            failed.add(attempt);

            ApiResponse failure = confirm(customer, attempt, "FAILURE");

            assertThat(failure.status()).isEqualTo(200);
            assertThat(failure.body().get("status").asString()).isEqualTo("FAILED");
            JsonNode pending = customer.get("/api/orders/" + order).body();
            assertThat(pending.get("status").asString()).isEqualTo("PENDING");
            assertThat(pending.get("deadline").asString()).as("a failure never extends the deadline").isEqualTo(DEADLINE);
            assertThat(pending.get("serverTime").asString()).isEqualTo("2030-01-01T09:0" + minute + ":00Z");
            assertThat(customer.get("/api/orders/current").body().get("id").asLong()).as("still the reservation")
                    .isEqualTo(order);
            assertThat(available("A1", "C3")).as("the seats stay held").containsExactly(false, false);
        }

        clock.set(Instant.parse(DEADLINE).minusMillis(1));
        long last = startPayment(customer, order).body().get("id").asLong();
        assertThat(confirm(customer, failed.getFirst(), "SUCCESS").status()).as("a failed attempt stays failed")
                .isEqualTo(409);
        ApiResponse paid = confirm(customer, last, "SUCCESS");

        assertThat(paid.status()).isEqualTo(200);
        assertThat(paid.body().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(paid.body().get("order").get("status").asString()).isEqualTo("PAID");
        assertThat(paid.body().get("tickets").valueStream().map(ticket -> ticket.get("seatLabel").asString()))
                .containsExactly("A1", "C3");
        assertThat(storedAttempts(order))
                .containsExactly("FAILED 400000", "FAILED 400000", "FAILED 400000", "SUCCEEDED 400000");
        assertThat(storedOrder(order)).isEqualTo("PAID");
        assertThat(soldSeats()).containsExactly("A1", "C3");
        invariants.assertSatisfied();
    }

    @Test
    void attempts_and_issued_tickets_are_shown_after_a_reload_and_hidden_from_other_customers() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);
        long order = order(owner, "A1", "C3");
        long attempt = startPayment(owner, order).body().get("id").asLong();
        clock.advance(Duration.ofMinutes(1));

        ApiResponse open = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/payment-attempts/" + id), owner, other, attempt, attempt + 1000);
        assertThat(open.body().get("status").asString()).isEqualTo("OPEN");
        assertThat(open.body().get("order").get("serverTime").asString()).isEqualTo("2030-01-01T09:01:00Z");

        ApiResponse paid = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> confirm(as, id, "SUCCESS"), owner, other, attempt, attempt + 1000);
        assertThat(paid.body().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(owner.get("/api/payment-attempts/" + attempt).body().get("tickets"))
                .isEqualTo(paid.body().get("tickets"));

        ApiResponse issued = OwnershipIsolation.assertHiddenFromOthers(
                (as, id) -> as.get("/api/orders/" + id + "/tickets"), owner, other, order, order + 1000);
        assertThat(issued.body().get("order").get("status").asString()).isEqualTo("PAID");
        assertThat(issued.body().get("order").get("show").get("eventName").asString()).isEqualTo(EVENT_1);
        assertThat(issued.body().get("tickets")).isEqualTo(paid.body().get("tickets"));
        assertThat(issued.body().get("tickets").valueStream()).allMatch(ticket -> !ticket.has("code"));
    }

    @Test
    void the_payment_and_ticket_endpoints_are_documented_in_openapi() {
        JsonNode paths = api.get("/api/docs").body().get("paths");

        assertThat(paths.has("/api/orders/{orderId}/payment-attempts")).isTrue();
        assertThat(paths.has("/api/payment-attempts/{attemptId}")).isTrue();
        assertThat(paths.has("/api/payment-attempts/{attemptId}/confirm")).isTrue();
        assertThat(paths.has("/api/orders/{orderId}/tickets")).isTrue();
    }

    // --- helpers -------------------------------------------------------------------------------

    private ApiResponse startPayment(BrowserSession customer, long order) {
        return customer.post("/api/orders/" + order + "/payment-attempts", null);
    }

    private ApiResponse confirm(BrowserSession customer, long attempt, String outcome) {
        return customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", outcome));
    }

    /** Holds these seats of {@link #show}, checks them out and returns the Pending Order's id. */
    private long order(BrowserSession customer, String... labels) {
        return checkout(customer, hold(customer, labels));
    }

    private ApiResponse acquire(BrowserSession customer, String... labels) {
        return customer.post("/api/holds",
                Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds(labels)));
    }

    private JsonNode hold(BrowserSession customer, String... labels) {
        ApiResponse hold = acquire(customer, labels);
        assertThat(hold.status()).as("acquiring %s", List.of(labels)).isEqualTo(201);
        return hold.body();
    }

    private long checkout(BrowserSession customer, JsonNode hold) {
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.get("id").asLong(), "revision", hold.get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        return order.body().get("id").asLong();
    }

    private List<Boolean> available(String... labels) {
        JsonNode seats = api.get("/api/shows/" + show).body().get("seats");
        return List.of(labels).stream()
                .map(label -> seats.valueStream().filter(seat -> seat.get("label").asString().equals(label))
                        .findFirst().orElseThrow().get("available").asBoolean())
                .toList();
    }

    /** The labels of {@link #show}'s Sold ShowSeats in seat-map order. */
    private List<String> soldSeats() {
        return jdbc.sql("""
                        select st.label from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and ss.status = 'SOLD' order by st.row_label, st.seat_number""")
                .param(show).query(String.class).list();
    }

    /** The Order's attempts as "status amount", oldest first. */
    private List<String> storedAttempts(long order) {
        return jdbc.sql("select status, amount from payment_attempt where order_id = ? order by id").param(order)
                .query((rs, row) -> rs.getString("status") + " " + rs.getLong("amount")).list();
    }

    /**
     * {@code repeat} is the response {@code first} was, apart from the Order's {@code serverTime}:
     * like the {@code Date} header, that is the server's time when the response was made, so it is
     * asserted to be the Clock's time now and is otherwise not compared.
     */
    private void assertSameResponseAsFirst(ApiResponse repeat, ApiResponse first, String description) {
        assertThat(repeat.body().get("order").get("serverTime").asString()).as(description + " serverTime")
                .isEqualTo(clock.instant().toString());
        ObjectNode asAtFirst = (ObjectNode) repeat.body().deepCopy();
        ((ObjectNode) asAtFirst.get("order")).set("serverTime", first.body().get("order").get("serverTime"));
        Responses.assertIndistinguishable(new ApiResponse(repeat.status(), asAtFirst, repeat.headers()), first,
                description);
    }

    /** The conflict for an attempt already recorded as {@code recorded}, which it carries; returns its body. */
    private static JsonNode assertOutcomeConflict(ApiResponse response, String recorded) {
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.body().get("reason").asString()).isEqualTo("OUTCOME_CONFLICT");
        assertThat(response.body().get("attempt").get("status").asString()).isEqualTo(recorded);
        return response.body();
    }

    /**
     * Injects a fault into the middle of Ticket issuance: inserting a Ticket for an Order that
     * already has one raises an error. Drop the function {@code inject_ticket_fault()} with
     * {@code cascade} afterwards, which drops its trigger too; the next fresh database drops both
     * anyway.
     */
    private void failTicketIssuanceAfterTheFirstTicket() {
        jdbc.sql("""
                        create or replace function inject_ticket_fault() returns trigger language plpgsql as $$
                        begin
                            if exists (select 1 from ticket where order_id = new.order_id) then
                                raise exception 'Injected fault while issuing Tickets';
                            end if;
                            return new;
                        end $$""")
                .update();
        jdbc.sql("""
                        create trigger inject_ticket_fault before insert on ticket
                        for each row execute function inject_ticket_fault()""")
                .update();
    }

    /**
     * Every stored row a confirmation could change (Holds and their ShowSeats, Orders, ShowSeat
     * states, Payment Attempts and Tickets), one line per row, so two snapshots are equal exactly
     * when nothing was changed in between.
     */
    private List<String> bookingState() {
        return jdbc.sql("""
                        select 'hold ' || row(h.id, h.customer_id, h.status, h.deadline, h.revision)::text from hold h
                        union all select 'hold seat ' || row(hs.*)::text from hold_show_seat hs
                        union all select 'order ' || row(o.*)::text from customer_order o
                        union all select 'order seat ' || row(os.*)::text from order_show_seat os
                        union all select 'show seat ' || row(ss.id, ss.status)::text from show_seat ss
                        where ss.status <> 'AVAILABLE'
                        union all select 'attempt ' || row(pa.*)::text from payment_attempt pa
                        union all select 'ticket ' || row(t.*)::text from ticket t
                        order by 1""")
                .query(String.class).list();
    }

    /** The Order's Tickets as "show seat, code, reference, issued at", in id order. */
    private List<String> storedTickets(long order) {
        return jdbc.sql("select show_seat_id, code, reference, issued_at from ticket where order_id = ? order by id")
                .param(order)
                .query((rs, row) -> rs.getLong("show_seat_id") + " " + rs.getString("code") + " "
                        + rs.getString("reference") + " " + rs.getTimestamp("issued_at").toInstant())
                .list();
    }

    private String storedOrder(long order) {
        return jdbc.sql("select status from customer_order where id = ?").param(order).query(String.class).single();
    }

    private List<Long> showSeatIds(String... labels) {
        return List.of(labels).stream().map(this::showSeatId).toList();
    }

    private long showSeatId(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.label = ?""")
                .params(show, label).query(Long.class).single();
    }

    private long showId(String event, String venue) {
        return jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(event, venue).query(Long.class).single();
    }
}

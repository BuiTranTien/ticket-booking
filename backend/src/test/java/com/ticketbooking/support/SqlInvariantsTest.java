package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Proves each shared SQL invariant notices the corruption it exists to catch. Rows are written
 * directly with SQL because no feature can (or should) produce them.
 */
@IntegrationTest
class SqlInvariantsTest {

    @Autowired
    SqlInvariants invariants;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestCustomers customers;

    Instant now;
    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        now = clock.instant();
        show = insertShow();
    }

    @Test
    void freshly_seeded_data_satisfies_every_invariant() {
        assertThat(invariants.violations()).isEmpty();
        invariants.assertSatisfied();
    }

    @Test
    void assert_satisfied_fails_with_every_violation_listed() {
        long showSeat = insertShowSeat("A1");
        markSold(showSeat);

        assertThatThrownBy(invariants::assertSatisfied)
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Every Sold ShowSeat has exactly one Ticket")
                .hasMessageContaining("show_seat " + showSeat);
    }

    @Test
    void two_active_reservations_of_one_show_seat_violate_invariant_1() {
        long showSeat = insertShowSeat("A1");
        insertHold(insertCustomer(), now.plusSeconds(60), showSeat);
        insertHold(insertCustomer(), now.plusSeconds(60), showSeat);

        assertThat(invariants.violations()).containsExactly(
                "A ShowSeat has at most one active reservation: show_seat " + showSeat);
    }

    @Test
    void an_active_hold_on_a_sold_show_seat_violates_invariant_1() {
        long showSeat = insertShowSeat("A1");
        long buyer = insertCustomer();
        long order = insertOrder(buyer, insertHold(buyer, now.plusSeconds(60), showSeat), "PAID", now.plusSeconds(60), showSeat);
        markSold(showSeat);
        insertTicket(order, showSeat);
        insertHold(insertCustomer(), now.plusSeconds(60), showSeat);

        assertThat(invariants.violations()).containsExactly(
                "A ShowSeat has at most one active reservation: show_seat " + showSeat);
    }

    @Test
    void a_hold_past_its_deadline_no_longer_reserves_its_show_seats() {
        long showSeat = insertShowSeat("A1");
        insertHold(insertCustomer(), now, showSeat);
        insertHold(insertCustomer(), now.plusSeconds(60), showSeat);

        assertThat(invariants.violations()).isEmpty();
    }

    @Test
    void a_pending_order_and_another_customers_hold_on_one_show_seat_violate_invariant_1() {
        long showSeat = insertShowSeat("A1");
        long customer = insertCustomer();
        insertPendingOrder(customer, insertHold(customer, now.plusSeconds(60), showSeat), now.plusSeconds(60), showSeat);
        insertHold(insertCustomer(), now.plusSeconds(60), showSeat);

        assertThat(invariants.violations()).containsExactly(
                "A ShowSeat has at most one active reservation: show_seat " + showSeat);
    }

    @Test
    void a_checked_out_hold_and_its_pending_order_are_one_reservation() {
        long showSeat = insertShowSeat("A1");
        long customer = insertCustomer();
        long hold = insertHold(customer, now.plusSeconds(60), showSeat);
        insertPendingOrder(customer, hold, now.plusSeconds(60), showSeat);

        assertThat(invariants.violations()).isEmpty();
    }

    @Test
    void a_sold_show_seat_without_a_ticket_violates_invariant_2() {
        long showSeat = insertShowSeat("A1");
        long customer = insertCustomer();
        insertOrder(customer, insertHold(customer, now.plusSeconds(60), showSeat), "PAID", now.plusSeconds(60), showSeat);
        markSold(showSeat);

        assertThat(invariants.violations()).containsExactly(
                "Every Sold ShowSeat has exactly one Ticket: show_seat " + showSeat);
    }

    @Test
    void a_ticket_for_an_order_that_is_not_paid_violates_invariant_3() {
        long showSeat = insertShowSeat("A1");
        long customer = insertCustomer();
        long order = insertPendingOrder(customer, insertHold(customer, now.plusSeconds(60), showSeat), now.plusSeconds(60), showSeat);
        long ticket = insertTicket(order, showSeat);

        assertThat(invariants.violations()).containsExactly(
                "Every Ticket belongs to a Paid Order: ticket " + ticket);
    }

    @Test
    void a_ticket_or_sold_show_seat_for_a_cancelled_or_expired_order_violates_invariant_4() {
        long cancelledShowSeat = insertShowSeat("A1");
        long lateShowSeat = insertShowSeat("A2");
        long customer = insertCustomer();
        long otherCustomer = insertCustomer();
        long cancelled = insertOrder(customer, insertHold(customer, now.plusSeconds(60), cancelledShowSeat),
                "CANCELLED", now.plusSeconds(60), cancelledShowSeat);
        long expiredByDeadline = insertPendingOrder(otherCustomer,
                insertHold(otherCustomer, now.minusSeconds(1), lateShowSeat), now.minusSeconds(1), lateShowSeat);
        markSold(cancelledShowSeat);
        long ticket = insertTicket(expiredByDeadline, lateShowSeat);
        markSold(lateShowSeat);
        insertTicket(cancelled, cancelledShowSeat);

        assertThat(invariants.violations())
                .contains(
                        "No Ticket exists, and no ShowSeat is Sold, for an Expired or Cancelled Order: ticket " + ticket,
                        "No Ticket exists, and no ShowSeat is Sold, for an Expired or Cancelled Order: show_seat " + lateShowSeat,
                        "No Ticket exists, and no ShowSeat is Sold, for an Expired or Cancelled Order: show_seat " + cancelledShowSeat);
    }

    @Test
    void ticket_codes_are_unique_by_constraint_so_invariant_5_is_a_backstop() {
        long showSeat = insertShowSeat("A1");
        long otherShowSeat = insertShowSeat("A2");
        long customer = insertCustomer();
        long order = insertOrder(customer, insertHold(customer, now.plusSeconds(60), showSeat, otherShowSeat),
                "PAID", now.plusSeconds(60), showSeat, otherShowSeat);
        insertTicket(order, showSeat, "same-code");

        assertThatThrownBy(() -> insertTicket(order, otherShowSeat, "same-code"))
                .hasMessageContaining("ticket_code_key");
    }

    @Test
    void a_customer_with_two_active_reservations_violates_invariant_6() {
        long customer = insertCustomer();
        insertHold(customer, now.plusSeconds(60), insertShowSeat("A1"));
        long otherShowSeat = insertShowSeat("A2");
        insertPendingOrder(customer, insertHold(customer, now.plusSeconds(60), otherShowSeat),
                now.plusSeconds(60), otherShowSeat);

        assertThat(invariants.violations()).containsExactly(
                "No Customer has more than one active reservation: customer " + customer);
    }

    private long insertShow() {
        long venue = jdbc.sql("""
                        insert into venue (name, city, address, time_zone)
                        values ('Invariant Venue', 'Invariant City', '1 Test Street', 'UTC') returning id""")
                .query(Long.class).single();
        long event = jdbc.sql("""
                        insert into event (organizer_id, name, description, genre, status)
                        values ((select min(id) from account where role = 'ORGANIZER'), 'Invariant Event',
                                'For the invariant checks.', 'OTHER', 'PUBLISHED') returning id""")
                .query(Long.class).single();
        return jdbc.sql("insert into show (event_id, venue_id, starts_at, ends_at) values (?, ?, ?, ?) returning id")
                .params(event, venue, Timestamp.from(now.plus(Duration.ofDays(1))),
                        Timestamp.from(now.plus(Duration.ofDays(1)).plus(Duration.ofHours(2))))
                .query(Long.class).single();
    }

    private long insertShowSeat(String label) {
        long seat = jdbc.sql("""
                        insert into seat (venue_id, label, row_label, seat_number, category)
                        select venue_id, ?, ?, ?, 'STANDARD' from show where id = ? returning id""")
                .params(label, label.substring(0, 1), Integer.parseInt(label.substring(1)), show).query(Long.class).single();
        return jdbc.sql("insert into show_seat (show_id, seat_id, price) values (?, ?, 150000) returning id")
                .params(show, seat).query(Long.class).single();
    }

    private long insertCustomer() {
        return customers.create();
    }

    private long insertHold(long customer, Instant deadline, long... showSeats) {
        long hold = jdbc.sql("""
                        insert into hold (customer_id, show_id, status, deadline, created_at, request_id)
                        values (?, ?, 'ACTIVE', ?, ?, gen_random_uuid()) returning id""")
                .params(customer, show, Timestamp.from(deadline), Timestamp.from(now))
                .query(Long.class).single();
        for (long showSeat : showSeats) {
            jdbc.sql("insert into hold_show_seat (hold_id, show_seat_id) values (?, ?)").params(hold, showSeat).update();
        }
        return hold;
    }

    private long insertPendingOrder(long customer, long hold, Instant deadline, long... showSeats) {
        return insertOrder(customer, hold, "PENDING", deadline, showSeats);
    }

    private long insertOrder(long customer, long hold, String status, Instant deadline, long... showSeats) {
        long order = jdbc.sql("""
                        insert into customer_order (customer_id, hold_id, status, total, deadline, created_at, paid_at)
                        values (?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(customer, hold, status, 150000L * showSeats.length,
                        Timestamp.from(deadline), Timestamp.from(now), status.equals("PAID") ? Timestamp.from(now) : null)
                .query(Long.class).single();
        for (long showSeat : showSeats) {
            jdbc.sql("insert into order_show_seat (order_id, show_seat_id, price) values (?, ?, 150000)")
                    .params(order, showSeat).update();
        }
        return order;
    }

    private void markSold(long showSeat) {
        jdbc.sql("update show_seat set status = 'SOLD' where id = ?").param(showSeat).update();
    }

    private long insertTicket(long order, long showSeat) {
        return insertTicket(order, showSeat, UUID.randomUUID().toString());
    }

    private long insertTicket(long order, long showSeat, String code) {
        return jdbc.sql("""
                        insert into ticket (order_id, show_seat_id, code, reference, issued_at)
                        values (?, ?, ?, ?, ?) returning id""")
                .params(order, showSeat, code, UUID.randomUUID().toString().substring(0, 8),
                        Timestamp.from(now))
                .query(Long.class).single();
    }
}

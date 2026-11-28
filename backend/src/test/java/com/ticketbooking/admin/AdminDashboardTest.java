package com.ticketbooking.admin;

import static com.ticketbooking.support.SeedAccounts.ADMIN;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * The Admin dashboard (ADR 0006): Orders by status, Expired judged at the deadline by the Clock;
 * revenue across Paid Orders; tickets sold per Show; Accounts by Role; and the Order Confirmations
 * marked Failed (ADR 0008).
 */
@IntegrationTest
class AdminDashboardTest {

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers accounts;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FreshDatabase freshDatabase;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
    }

    @Test
    void the_dashboard_counts_orders_in_every_status_revenue_tickets_accounts_and_failed_confirmations() {
        long event = jdbc.sql("select id from event where name = ?").param(EVENT_1).query(Long.class).single();
        long showA = show(event, VENUE_A);
        long showB = show(event, VENUE_B);
        List<Long> seatsA = seats(showA);
        List<Long> seatsB = seats(showB);
        // Event 1 at Venue A: Premium 250 000; at Venue B: Premium 300 000.
        BrowserSession first = accounts.signIn(CUSTOMER_1);
        BrowserSession second = accounts.signIn(CUSTOMER_2);
        Bookings.paidOrder(first, List.of(seatsA.get(0), seatsA.get(1)));                  // 500 000 at A, Paid
        long failedToConfirm = Bookings.paidOrder(second, List.of(seatsB.get(0)));         // 300 000 at B, Paid
        long cancelled = Bookings.checkout(first, Bookings.hold(first, List.of(seatsA.get(2))));
        first.post("/api/orders/" + cancelled + "/cancel", null);                         // Cancelled
        Bookings.checkout(second, Bookings.hold(second, List.of(seatsA.get(3))));          // Expired at its deadline
        clock.advance(Duration.ofMinutes(5));
        Bookings.checkout(first, Bookings.hold(first, List.of(seatsB.get(1))));            // Pending
        Bookings.hold(second, List.of(seatsB.get(2)));                                     // only held
        api.register("new-customer@example.com", "new-customer-password", "New Customer");
        jdbc.sql("update order_confirmation_outbox set status = 'FAILED', attempts = 5 where order_id = ?")
                .param(failedToConfirm).update();

        JsonNode dashboard = accounts.signIn(ADMIN).get("/api/admin/dashboard").body();

        assertThat(counts(dashboard.get("ordersByStatus")))
                .isEqualTo(Map.of("PENDING", 1L, "PAID", 2L, "EXPIRED", 1L, "CANCELLED", 1L));
        assertThat(dashboard.get("currency").asString()).isEqualTo("VND");
        assertThat(dashboard.get("revenue").asLong()).isEqualTo(800_000);
        Map<Long, String> sold = dashboard.get("ticketsSoldPerShow").valueStream().collect(Collectors.toMap(
                s -> s.get("showId").asLong(), s -> s.get("ticketsSold").asInt() + "/" + s.get("capacity").asInt()));
        assertThat(sold).hasSize(9).containsEntry(showA, "2/40").containsEntry(showB, "1/60");
        assertThat(sold.entrySet().stream().filter(s -> s.getKey() != showA && s.getKey() != showB)
                .map(Map.Entry::getValue)).allMatch(s -> s.startsWith("0/"));
        assertThat(dashboard.get("ticketsSoldPerShow").get(0).get("eventName").isString()).isTrue();
        assertThat(counts(dashboard.get("accountsByRole")))
                .isEqualTo(Map.of("CUSTOMER", 3L, "ORGANIZER", 2L, "ADMIN", 1L));
        assertThat(dashboard.get("failedOrderConfirmations").asLong()).isEqualTo(1);
    }

    @Test
    void with_no_orders_every_status_counts_zero() {
        JsonNode dashboard = accounts.signIn(ADMIN).get("/api/admin/dashboard").body();

        assertThat(counts(dashboard.get("ordersByStatus")))
                .isEqualTo(Map.of("PENDING", 0L, "PAID", 0L, "EXPIRED", 0L, "CANCELLED", 0L));
        assertThat(dashboard.get("revenue").asLong()).isZero();
        assertThat(dashboard.get("failedOrderConfirmations").asLong()).isZero();
    }

    private static Map<String, Long> counts(JsonNode counts) {
        return counts.properties().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().asLong()));
    }

    private long show(long event, String venue) {
        return jdbc.sql("""
                        select s.id from show s join venue v on v.id = s.venue_id where s.event_id = ? and v.name = ?""")
                .params(event, venue).query(Long.class).single();
    }

    /** The Show's ShowSeats in seat-map order, so the first ones are Premium. */
    private List<Long> seats(long show) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? order by st.row_label, st.seat_number""")
                .param(show).query(Long.class).list();
    }
}

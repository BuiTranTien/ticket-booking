package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.SeedCatalogue.VENUE_B;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * Event Revenue (glossary): the sum of the totals of an Event's Paid Orders, per Show, with the
 * tickets sold out of capacity. Pending, Expired and Cancelled Orders never count, and the
 * Organizer learns nothing about who bought.
 */
@IntegrationTest
class EventRevenueTest {

    @Autowired
    TestCustomers accounts;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    void event_revenue_counts_only_paid_orders_per_show() {
        long event = jdbc.sql("select id from event where name = ?").param(EVENT_1).query(Long.class).single();
        long showA = show(event, VENUE_A);
        long showB = show(event, VENUE_B);
        List<Long> seatsA = seats(showA);
        List<Long> seatsB = seats(showB);
        // Event 1 at Venue A: Premium 250 000, Standard 150 000; at Venue B: Premium 300 000.
        BrowserSession first = accounts.signIn(CUSTOMER_1);
        BrowserSession second = accounts.signIn(CUSTOMER_2);
        Bookings.paidOrder(first, List.of(seatsA.get(0), seatsA.get(1)));          // 500 000 at A, Paid
        Bookings.paidOrder(second, List.of(seatsB.get(0)));                        // 300 000 at B, Paid
        long cancelled = Bookings.checkout(first, Bookings.hold(first, List.of(seatsA.get(2))));
        first.post("/api/orders/" + cancelled + "/cancel", null);                 // Cancelled
        Bookings.checkout(second, Bookings.hold(second, List.of(seatsA.get(3))));  // Pending, then Expired
        clock.advance(Duration.ofMinutes(5));
        BrowserSession later = accounts.signIn(CUSTOMER_1);
        Bookings.checkout(later, Bookings.hold(later, List.of(seatsB.get(1))));    // Pending
        Bookings.hold(accounts.signIn(CUSTOMER_2), List.of(seatsB.get(2)));        // only held

        JsonNode revenue = accounts.signIn(ORGANIZER_1).get("/api/organizer/events/" + event + "/revenue").body();

        assertThat(revenue.get("currency").asString()).isEqualTo("VND");
        assertThat(revenue.get("revenue").asLong()).isEqualTo(800_000);
        assertThat(revenue.get("ticketsSold").asInt()).isEqualTo(3);
        assertThat(revenue.get("capacity").asInt()).isEqualTo(100);
        assertThat(revenue.get("shows").valueStream()
                .map(s -> s.get("showId").asLong() + " " + s.get("revenue").asLong() + " " + s.get("ticketsSold").asInt()
                        + "/" + s.get("capacity").asInt()))
                .containsExactly(showA + " 500000 2/40", showB + " 300000 1/60");
        assertThat(revenue.toString()).as("no Customer identity")
                .doesNotContain("customer", "Customer", "@example.com", "orderId");
    }

    @Test
    void an_event_without_sales_has_no_revenue() {
        BrowserSession organizer = accounts.signIn(ORGANIZER_1);
        long event = organizer.post("/api/organizer/events", Map.of("name", "Quiet night")).body().get("id").asLong();

        JsonNode revenue = organizer.get("/api/organizer/events/" + event + "/revenue").body();

        assertThat(revenue.get("revenue").asLong()).isZero();
        assertThat(revenue.get("shows").isEmpty()).isTrue();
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

package com.ticketbooking.hold;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_2;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/**
 * The {@code demo} profile shortens the Hold duration to one minute so expiry can be watched live
 * in the browser demo (docs/demo.md). The agreed fifteen minutes stays the default, proven in
 * {@link HoldLifecycleTest}.
 */
@IntegrationTest
@ActiveProfiles("demo")
class DemoProfileTest {

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
    }

    @Test
    void a_hold_lasts_one_minute_and_its_seats_are_free_again_at_that_deadline() {
        BrowserSession owner = customers.signIn(CUSTOMER_1);
        BrowserSession other = customers.signIn(CUSTOMER_2);

        ApiResponse held = acquire(owner, "A1");
        assertThat(held.status()).isEqualTo(201);
        Instant deadline = Instant.parse("2030-01-01T09:01:00Z");
        assertThat(Instant.parse(held.body().get("deadline").asString())).isEqualTo(deadline);
        assertThat(jdbc.sql("select deadline from hold where id = ?").param(held.body().get("id").asLong())
                .query((rs, row) -> rs.getTimestamp("deadline").toInstant()).single()).isEqualTo(deadline);

        clock.set(deadline.minusMillis(1));
        assertThat(acquire(other, "A1").status()).as("still held just before the deadline").isEqualTo(409);

        clock.set(deadline);
        assertThat(acquire(other, "A1").status()).as("free at the deadline").isEqualTo(201);
    }

    private ApiResponse acquire(BrowserSession customer, String label) {
        return customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(),
                "showSeatIds", List.of(showSeatId(label))));
    }

    private long showSeatId(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        join show s on s.id = ss.show_id join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ? and st.label = ?""")
                .params(EVENT_1, VENUE_A, label).query(Long.class).single();
    }
}

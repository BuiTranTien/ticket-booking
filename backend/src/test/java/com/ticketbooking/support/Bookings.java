package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** A Customer's way through booking over HTTP, for tests whose subject is something else: hold, check out, pay. */
public final class Bookings {

    /**
     * The default Hold duration (ADR 0010), which checkout keeps for the Pending Order (ADR 0004).
     * {@code HoldLifecycleTest} proves the configured value; other tests move the Clock by this.
     */
    public static final Duration HOLD_DURATION = Duration.ofMinutes(15);

    /** The deadline of every Hold acquired at the test Clock's default instant. */
    public static final Instant DEFAULT_DEADLINE = MutableClock.DEFAULT_INSTANT.plus(HOLD_DURATION);

    private Bookings() {
    }

    /** Acquires a Hold of these ShowSeats; the raw response, which may be a refusal. */
    public static ApiResponse acquire(BrowserSession customer, List<Long> showSeatIds) {
        return customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(), "showSeatIds", showSeatIds));
    }

    /** A new Hold of these ShowSeats; fails the test if it is refused. */
    public static JsonNode hold(BrowserSession customer, List<Long> showSeatIds) {
        ApiResponse hold = acquire(customer, showSeatIds);
        assertThat(hold.status()).as("acquiring %s", showSeatIds).isEqualTo(201);
        return hold.body();
    }

    /** Checks the Hold out into a Pending Order; returns its id. */
    public static long checkout(BrowserSession customer, JsonNode hold) {
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.get("id").asLong(), "revision", hold.get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        return order.body().get("id").asLong();
    }

    /** Pays the Pending Order successfully on the mock gateway. */
    public static void pay(BrowserSession customer, long order) {
        ApiResponse attempt = customer.post("/api/orders/" + order + "/payment-attempts", null);
        assertThat(attempt.status()).as("starting to pay").isEqualTo(201);
        ApiResponse confirmed = customer.post("/api/payment-attempts/" + attempt.body().get("id").asLong() + "/confirm",
                Map.of("outcome", "SUCCESS"));
        assertThat(confirmed.status()).as("paying").isEqualTo(200);
        assertThat(confirmed.body().get("order").get("status").asString()).isEqualTo("PAID");
    }

    /** A Paid Order of these ShowSeats; returns its id. */
    public static long paidOrder(BrowserSession customer, List<Long> showSeatIds) {
        long order = checkout(customer, hold(customer, showSeatIds));
        pay(customer, order);
        return order;
    }
}

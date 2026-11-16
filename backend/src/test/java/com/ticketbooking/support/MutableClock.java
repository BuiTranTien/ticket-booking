package com.ticketbooking.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A controllable {@link Clock} that replaces the application's time source in tests. Time only
 * moves when a test sets or advances it, so deadlines are tested at exact boundaries and never
 * waited for with sleeps. Safe to read from many threads.
 */
public final class MutableClock extends Clock {

    /** The instant every test class starts from after a database reset. */
    public static final Instant DEFAULT_INSTANT = Instant.parse("2030-01-01T09:00:00Z");

    private final AtomicReference<Instant> now = new AtomicReference<>(DEFAULT_INSTANT);

    public void set(Instant instant) {
        now.set(instant);
    }

    public void advance(Duration duration) {
        now.updateAndGet(current -> current.plus(duration));
    }

    public void reset() {
        set(DEFAULT_INSTANT);
    }

    @Override
    public Instant instant() {
        return now.get();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException("The application clock always runs in UTC");
    }
}

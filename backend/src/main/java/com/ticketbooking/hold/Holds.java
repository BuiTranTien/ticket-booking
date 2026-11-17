package com.ticketbooking.hold;

import com.ticketbooking.catalogue.SeatCategory;
import com.ticketbooking.hold.HoldView.HeldSeat;
import com.ticketbooking.hold.HoldView.HoldStatus;
import com.ticketbooking.hold.HoldView.ShowRef;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seat Holds (ADR 0003). A Customer has at most one active Hold, of one to {@value #MAX_SEATS}
 * ShowSeats of one Show, with one deadline a fixed duration after the server acquired it.
 *
 * <p>A Hold is never expired by a background job: it is active while it is not cancelled and the
 * Clock is before its deadline, so its ShowSeats are free again exactly at the deadline.
 *
 * <p>Concurrency. Each change runs in one transaction that first locks the Customer's row, which
 * serialises all of one Customer's acquisitions (one active Hold, one Hold per request id), then
 * locks the requested ShowSeat rows in id order, so requests naming the same seats in any order
 * queue up instead of deadlocking. Every judgement of availability or expiry reads the Clock after
 * those locks are held.
 */
@Component
class Holds {

    static final int MAX_SEATS = 6;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration duration;

    Holds(JdbcClient jdbc, TransactionTemplate transaction, Clock clock,
          @Value("${ticket-booking.hold.duration}") Duration duration) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
        this.duration = duration;
    }

    /** The outcome of an acquisition request. */
    sealed interface Acquisition {

        /** A new Hold was created. */
        record Acquired(HoldView hold) implements Acquisition {
        }

        /** Nothing was reserved because these ShowSeats are Sold or reserved by someone. */
        record SeatsUnavailable(List<SeatRef> showSeats) implements Acquisition {
        }

        /**
         * The request had already created {@code hold}, which is returned in its current state,
         * active, cancelled or expired, with its original deadline.
         */
        record Retried(HoldView hold) implements Acquisition {
        }

        /** The request id already created a Hold of other ShowSeats; nothing changed. */
        record RequestReused() implements Acquisition {
        }

        /** The Customer already has this active Hold; it was left exactly as it was. */
        record HoldExists(HoldView hold) implements Acquisition {
        }

        /** The selection itself is not a possible Hold; {@code message} explains why. */
        record Invalid(String message) implements Acquisition {
        }
    }

    /** A ShowSeat named by its seat label. */
    record SeatRef(long id, String label) {
    }

    /**
     * Reserves all of {@code showSeatIds} for the Customer, or none of them. Nothing about an
     * existing Hold changes unless a new Hold is created.
     */
    Acquisition acquire(long customer, UUID requestId, List<Long> showSeatIds) {
        if (showSeatIds.isEmpty()) {
            return new Acquisition.Invalid("Choose at least one seat.");
        }
        if (showSeatIds.size() > MAX_SEATS) {
            return new Acquisition.Invalid("A Hold can have at most " + MAX_SEATS + " seats.");
        }
        List<Long> seats = showSeatIds.stream().sorted().distinct().toList();
        if (seats.size() != showSeatIds.size()) {
            return new Acquisition.Invalid("Each seat can be chosen only once.");
        }
        return transaction.execute(status -> {
            lockCustomer(customer);
            Optional<Long> earlier = holdOfRequest(customer, requestId);
            if (earlier.isPresent()) {
                HoldView hold = view(customer, earlier.get(), now()).orElseThrow();
                List<Long> heldSeats = hold.seats().stream().map(HeldSeat::id).sorted().toList();
                return heldSeats.equals(seats) ? new Acquisition.Retried(hold) : new Acquisition.RequestReused();
            }
            List<LockedSeat> locked = lockShowSeats(seats);
            if (locked.size() != seats.size()) {
                return new Acquisition.Invalid("Some of these seats do not exist.");
            }
            long show = locked.getFirst().showId();
            if (locked.stream().anyMatch(seat -> seat.showId() != show)) {
                return new Acquisition.Invalid("All seats of a Hold must be for the same Show.");
            }
            Instant now = now();
            Optional<Long> active = activeHold(customer, now);
            if (active.isPresent()) {
                return new Acquisition.HoldExists(view(customer, active.get(), now).orElseThrow());
            }
            List<SeatRef> unavailable = unavailable(seats, now);
            if (!unavailable.isEmpty()) {
                return new Acquisition.SeatsUnavailable(unavailable);
            }
            long hold = jdbc.sql("""
                            insert into hold (customer_id, show_id, status, deadline, created_at, request_id)
                            values (?, ?, 'ACTIVE', ?, ?, ?) returning id""")
                    .params(customer, show, Timestamp.from(now.plus(duration)), Timestamp.from(now), requestId)
                    .query(Long.class).single();
            for (long seat : seats) {
                jdbc.sql("insert into hold_show_seat (hold_id, show_seat_id) values (?, ?)").params(hold, seat).update();
            }
            return new Acquisition.Acquired(view(customer, hold, now).orElseThrow());
        });
    }

    /** The Customer's active Hold, if any: what every tab and device resumes. */
    Optional<HoldView> current(long customer) {
        Instant now = now();
        return activeHold(customer, now).flatMap(hold -> view(customer, hold, now));
    }

    /** The Customer's own Hold in its current state; empty for another Customer's Hold or an unknown id. */
    Optional<HoldView> find(long customer, long hold) {
        return view(customer, hold, now());
    }

    /**
     * Cancels the Customer's Hold, releasing its ShowSeats at once, and returns it. A Hold that is
     * already cancelled or expired is returned unchanged, so a repeated cancellation is harmless.
     * Empty for another Customer's Hold or an unknown id.
     */
    Optional<HoldView> cancel(long customer, long hold) {
        return transaction.execute(status -> {
            boolean found = jdbc.sql("select id from hold where id = ? and customer_id = ? for no key update")
                    .params(hold, customer).query(Long.class).optional().isPresent();
            if (!found) {
                return Optional.<HoldView>empty();
            }
            Instant now = now();
            jdbc.sql("update hold set status = 'CANCELLED' where id = ? and status = 'ACTIVE' and deadline > ?")
                    .params(hold, Timestamp.from(now))
                    .update();
            return view(customer, hold, now);
        });
    }

    private void lockCustomer(long customer) {
        jdbc.sql("select id from customer where id = ? for no key update").param(customer).query(Long.class).single();
    }

    /** Locks the existing ShowSeats among {@code sortedIds} in id order and returns them. */
    private List<LockedSeat> lockShowSeats(List<Long> sortedIds) {
        return jdbc.sql("select id, show_id from show_seat where id = any(?) order by id for no key update")
                .param(sortedIds.toArray(Long[]::new))
                .query((rs, row) -> new LockedSeat(rs.getLong("id"), rs.getLong("show_id")))
                .list();
    }

    private Optional<Long> holdOfRequest(long customer, UUID requestId) {
        return jdbc.sql("select id from hold where customer_id = ? and request_id = ?")
                .params(customer, requestId)
                .query(Long.class)
                .optional();
    }

    /** The Customer's Hold that is active at {@code now}: not cancelled, before its deadline, not checked out. */
    private Optional<Long> activeHold(long customer, Instant now) {
        return jdbc.sql("""
                        select h.id from hold h
                        where h.customer_id = ? and h.status = 'ACTIVE' and h.deadline > ?
                          and not exists (select 1 from customer_order o where o.hold_id = h.id)""")
                .params(customer, Timestamp.from(now))
                .query(Long.class)
                .optional();
    }

    /**
     * The ShowSeats among {@code ids} that are Sold or reserved at {@code now} by an active Hold
     * (not cancelled, before its deadline, not checked out) or a Pending Order before its deadline.
     */
    private List<SeatRef> unavailable(List<Long> ids, Instant now) {
        return jdbc.sql("""
                        select ss.id, st.label
                        from show_seat ss
                        join seat st on st.id = ss.seat_id
                        where ss.id = any(:ids)
                          and (ss.status = 'SOLD'
                               or exists (
                                   select 1 from hold_show_seat hs join hold h on h.id = hs.hold_id
                                   where hs.show_seat_id = ss.id and h.status = 'ACTIVE' and h.deadline > :now
                                     and not exists (select 1 from customer_order o where o.hold_id = h.id))
                               or exists (
                                   select 1 from order_show_seat os join customer_order o on o.id = os.order_id
                                   where os.show_seat_id = ss.id and o.status = 'PENDING' and o.deadline > :now))
                        order by st.row_label, st.seat_number""")
                .param("ids", ids.toArray(Long[]::new))
                .param("now", Timestamp.from(now))
                .query((rs, row) -> new SeatRef(rs.getLong("id"), rs.getString("label")))
                .list();
    }

    /** The Clock to the microsecond, which is what PostgreSQL stores, so stored and returned times agree. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private Optional<HoldView> view(long customer, long hold, Instant now) {
        return jdbc.sql("""
                        select h.id, h.status, h.deadline, s.id as show_id, e.name as event_name,
                               v.name as venue_name, v.time_zone, s.starts_at, s.ends_at
                        from hold h
                        join show s on s.id = h.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where h.id = ? and h.customer_id = ?""")
                .params(hold, customer)
                .query((rs, row) -> {
                    Instant deadline = rs.getTimestamp("deadline").toInstant();
                    return new HoldView(rs.getLong("id"), status(rs.getString("status"), deadline, now), deadline, now,
                            new ShowRef(rs.getLong("show_id"), rs.getString("event_name"), rs.getString("venue_name"),
                                    rs.getString("time_zone"), rs.getTimestamp("starts_at").toInstant(),
                                    rs.getTimestamp("ends_at").toInstant()),
                            seats(hold));
                })
                .optional();
    }

    private static HoldStatus status(String stored, Instant deadline, Instant now) {
        if (stored.equals("CANCELLED")) {
            return HoldStatus.CANCELLED;
        }
        return now.isBefore(deadline) ? HoldStatus.ACTIVE : HoldStatus.EXPIRED;
    }

    private List<HeldSeat> seats(long hold) {
        return jdbc.sql("""
                        select ss.id, st.label, st.category, ss.price
                        from hold_show_seat hs
                        join show_seat ss on ss.id = hs.show_seat_id
                        join seat st on st.id = ss.seat_id
                        where hs.hold_id = ?
                        order by st.row_label, st.seat_number""")
                .param(hold)
                .query((rs, row) -> new HeldSeat(rs.getLong("id"), rs.getString("label"),
                        SeatCategory.valueOf(rs.getString("category")), rs.getLong("price")))
                .list();
    }

    private record LockedSeat(long id, long showId) {
    }
}

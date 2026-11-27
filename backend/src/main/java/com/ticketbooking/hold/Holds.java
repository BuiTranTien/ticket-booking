package com.ticketbooking.hold;

import com.ticketbooking.catalogue.SalesCutoff;
import com.ticketbooking.catalogue.SeatCategory;
import com.ticketbooking.hold.HoldView.HeldSeat;
import com.ticketbooking.hold.HoldView.HoldStatus;
import com.ticketbooking.hold.HoldView.ShowRef;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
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
 * share-locks the Events of the requested ShowSeats, so a Hold and an unpublish never overlap
 * (ADR 0007), then locks the requested ShowSeat rows in id order, so requests naming the same seats
 * in any order queue up instead of deadlocking. Every judgement of availability or expiry reads the Clock after
 * those locks are held.
 */
@Component
public class Holds {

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

        /** The Customer's reservation is the Pending Order {@code orderId}, checked out from their Hold. */
        record OrderPending(long orderId) implements Acquisition {
        }

        /** The selection is for a Show that has started, past its Sales Cutoff; nothing changed. */
        record SalesClosed() implements Acquisition {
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
        Optional<String> invalid = invalidSelection(showSeatIds);
        if (invalid.isPresent()) {
            return new Acquisition.Invalid(invalid.get());
        }
        List<Long> seats = showSeatIds.stream().sorted().toList();
        return transaction.execute(status -> {
            lockCustomer(customer);
            Optional<Long> earlier = holdOfRequest(customer, requestId);
            if (earlier.isPresent()) {
                HoldView hold = view(customer, earlier.get(), now()).orElseThrow();
                List<Long> heldSeats = hold.seats().stream().map(HeldSeat::id).sorted().toList();
                // Once its selection has been replaced, the Hold no longer shows what the request
                // asked for, so any repeat of that request is taken as a retry.
                boolean replaced = hold.revision() > 1;
                return replaced || heldSeats.equals(seats) ? new Acquisition.Retried(hold) : new Acquisition.RequestReused();
            }
            List<LockedSeat> locked = lockShowSeats(seats);
            Optional<String> wrongSeats = invalidShowSeats(locked, seats.size());
            if (wrongSeats.isPresent()) {
                return new Acquisition.Invalid(wrongSeats.get());
            }
            long show = locked.getFirst().showId();
            Instant now = now();
            if (salesClosed(show, now)) {
                return new Acquisition.SalesClosed();
            }
            Optional<Long> active = activeHold(customer, now);
            if (active.isPresent()) {
                return new Acquisition.HoldExists(view(customer, active.get(), now).orElseThrow());
            }
            Optional<Long> pendingOrder = pendingOrder(customer, now);
            if (pendingOrder.isPresent()) {
                return new Acquisition.OrderPending(pendingOrder.get());
            }
            List<SeatRef> unavailable = unavailable(seats, now, null);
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
            markHeld(show, now);
            return new Acquisition.Acquired(view(customer, hold, now).orElseThrow());
        });
    }

    /** The outcome of a request to replace a Hold's selection. Anything but {@link Replaced} changed nothing. */
    sealed interface Replacement {

        /** The Hold now has exactly the new selection, with its original deadline. */
        record Replaced(HoldView hold) implements Replacement {
        }

        /** These ShowSeats of the new selection are Sold or reserved by someone else. */
        record SeatsUnavailable(List<SeatRef> showSeats) implements Replacement {
        }

        /** The request was made from an older revision than {@code hold}, which is the current state. */
        record Stale(HoldView hold) implements Replacement {
        }

        /** {@code hold} is cancelled, expired or checked out and can no longer change. */
        record NotActive(HoldView hold) implements Replacement {
        }

        /** The new selection is for a Show that has started, past its Sales Cutoff. */
        record SalesClosed() implements Replacement {
        }

        /** The new selection is not a possible Hold; {@code message} explains why. */
        record Invalid(String message) implements Replacement {
        }

        /** Another Customer's Hold or an unknown id. */
        record NotFound() implements Replacement {
        }
    }

    /**
     * Replaces the selection of the Customer's Hold made at {@code revision} with
     * {@code showSeatIds}, which may be of another Show: the new ShowSeats are reserved and the
     * ones left out released together, or nothing changes. The deadline never changes.
     */
    Replacement replace(long customer, long hold, int revision, List<Long> showSeatIds) {
        Optional<String> invalid = invalidSelection(showSeatIds);
        if (invalid.isPresent()) {
            return new Replacement.Invalid(invalid.get());
        }
        List<Long> seats = showSeatIds.stream().sorted().toList();
        return transaction.execute(status -> {
            lockCustomer(customer);
            Optional<Integer> currentRevision = lockHold(customer, hold);
            if (currentRevision.isEmpty()) {
                return new Replacement.NotFound();
            }
            List<Long> held = jdbc.sql("select show_seat_id from hold_show_seat where hold_id = ?")
                    .param(hold).query(Long.class).list();
            List<Long> toLock = Stream.concat(seats.stream(), held.stream()).sorted().distinct().toList();
            List<LockedSeat> locked = lockShowSeats(toLock).stream().filter(seat -> seats.contains(seat.id())).toList();
            Instant now = now();
            if (activeHold(customer, now).filter(active -> active == hold).isEmpty()) {
                return new Replacement.NotActive(view(customer, hold, now).orElseThrow());
            }
            if (currentRevision.get() != revision) {
                return new Replacement.Stale(view(customer, hold, now).orElseThrow());
            }
            Optional<String> wrongSeats = invalidShowSeats(locked, seats.size());
            if (wrongSeats.isPresent()) {
                return new Replacement.Invalid(wrongSeats.get());
            }
            if (salesClosed(locked.getFirst().showId(), now)) {
                return new Replacement.SalesClosed();
            }
            List<SeatRef> unavailable = unavailable(seats, now, hold);
            if (!unavailable.isEmpty()) {
                return new Replacement.SeatsUnavailable(unavailable);
            }
            jdbc.sql("delete from hold_show_seat where hold_id = ?").param(hold).update();
            for (long seat : seats) {
                jdbc.sql("insert into hold_show_seat (hold_id, show_seat_id) values (?, ?)").params(hold, seat).update();
            }
            jdbc.sql("update hold set show_id = ?, revision = revision + 1 where id = ?")
                    .params(locked.getFirst().showId(), hold).update();
            markHeld(locked.getFirst().showId(), now);
            return new Replacement.Replaced(view(customer, hold, now).orElseThrow());
        });
    }

    /** The Customer's active Hold, if any: what every tab and device resumes. */
    Optional<HoldView> current(long customer) {
        Instant now = now();
        return activeHold(customer, now).flatMap(hold -> view(customer, hold, now));
    }

    /** The Customer's own Hold in its current state; empty for another Customer's Hold or an unknown id. */
    public Optional<HoldView> find(long customer, long hold) {
        return view(customer, hold, now());
    }

    /** The outcome of a request to cancel a Hold. */
    sealed interface Cancellation {

        /**
         * {@code hold} is cancelled, or was already cancelled, expired or checked out and is
         * returned unchanged, so a repeated cancellation is harmless. A checked-out Hold's
         * reservation belongs to its Order, which is cancelled on its own.
         */
        record Cancelled(HoldView hold) implements Cancellation {
        }

        /** The active Hold was changed since {@code revision}; nothing changed and {@code hold} is its current state. */
        record Stale(HoldView hold) implements Cancellation {
        }

        /** Another Customer's Hold or an unknown id. */
        record NotFound() implements Cancellation {
        }
    }

    /**
     * Cancels the Customer's Hold made at {@code revision}, releasing its ShowSeats at once. A Hold
     * that is already cancelled, expired or checked out is returned unchanged whatever the revision.
     */
    Cancellation cancel(long customer, long hold, int revision) {
        return transaction.execute(status -> {
            Optional<Integer> currentRevision = lockHold(customer, hold);
            if (currentRevision.isEmpty()) {
                return new Cancellation.NotFound();
            }
            Instant now = now();
            HoldView current = view(customer, hold, now).orElseThrow();
            if (current.status() != HoldStatus.ACTIVE) {
                return new Cancellation.Cancelled(current);
            }
            if (currentRevision.get() != revision) {
                return new Cancellation.Stale(current);
            }
            jdbc.sql("update hold set status = 'CANCELLED' where id = ?").param(hold).update();
            return new Cancellation.Cancelled(view(customer, hold, now).orElseThrow());
        });
    }

    /** Locks the Customer's Hold and returns its revision; empty for another Customer's Hold or an unknown id. */
    private Optional<Integer> lockHold(long customer, long hold) {
        return jdbc.sql("select revision from hold where id = ? and customer_id = ? for no key update")
                .params(hold, customer).query(Integer.class).optional();
    }

    /** Why {@code showSeatIds} can never be a Hold, judged without the database: empty, too many or repeated. */
    private static Optional<String> invalidSelection(List<Long> showSeatIds) {
        if (showSeatIds.isEmpty()) {
            return Optional.of("Choose at least one seat.");
        }
        if (showSeatIds.size() > MAX_SEATS) {
            return Optional.of("A Hold can have at most " + MAX_SEATS + " seats.");
        }
        if (showSeatIds.stream().distinct().count() != showSeatIds.size()) {
            return Optional.of("Each seat can be chosen only once.");
        }
        return Optional.empty();
    }

    /**
     * Why the {@code requested} ShowSeats, of which {@code locked} exist, can never be a Hold. A
     * Draft Event's ShowSeats are answered exactly as if they did not exist (ADR 0007).
     */
    private static Optional<String> invalidShowSeats(List<LockedSeat> locked, int requested) {
        if (locked.size() != requested || !locked.stream().allMatch(LockedSeat::published)) {
            return Optional.of("Some of these seats do not exist.");
        }
        long show = locked.getFirst().showId();
        if (locked.stream().anyMatch(seat -> seat.showId() != show)) {
            return Optional.of("All seats of a Hold must be for the same Show.");
        }
        return Optional.empty();
    }

    /**
     * Whether {@code show} is past its {@link SalesCutoff} at {@code now}. A Show's start time
     * changes only before its first Hold, and such a change locks the Show's ShowSeats, which the
     * caller already holds locks on, so it is read without a lock of its own.
     */
    private boolean salesClosed(long show, Instant now) {
        Instant startsAt = jdbc.sql("select starts_at from show where id = ?").param(show)
                .query((rs, row) -> rs.getTimestamp("starts_at").toInstant()).single();
        return !SalesCutoff.salesOpen(startsAt, now);
    }

    /**
     * Records the Show's first Hold, from which on its Organizer can no longer change or remove it
     * (ADR 0007). Runs while the Hold's ShowSeats are locked, which a change to the Show waits for.
     */
    private void markHeld(long show, Instant now) {
        jdbc.sql("update show set first_held_at = ? where id = ? and first_held_at is null")
                .params(Timestamp.from(now), show).update();
    }

    private void lockCustomer(long customer) {
        jdbc.sql("select id from account where id = ? for no key update").param(customer).query(Long.class).single();
    }

    /**
     * Locks the existing ShowSeats among {@code sortedIds} in id order and returns them, each with
     * whether its Show's Event is Published.
     */
    private List<LockedSeat> lockShowSeats(List<Long> sortedIds) {
        // The Events first, shared: publishing and unpublishing lock the Event row exclusively, so
        // a Hold never slips in beside an unpublish, and a change to a Show locks its Event before
        // its ShowSeats, as this does.
        jdbc.sql("""
                        select e.id from event e
                        where e.id in (select s.event_id from show_seat ss join show s on s.id = ss.show_id
                                       where ss.id = any(?))
                        order by e.id
                        for share""")
                .param(sortedIds.toArray(Long[]::new))
                .query(Long.class).list();
        return jdbc.sql("""
                        select ss.id, ss.show_id, e.status = 'PUBLISHED' as published
                        from show_seat ss join show s on s.id = ss.show_id join event e on e.id = s.event_id
                        where ss.id = any(?)
                        order by ss.id
                        for no key update of ss""")
                .param(sortedIds.toArray(Long[]::new))
                .query((rs, row) -> new LockedSeat(rs.getLong("id"), rs.getLong("show_id"), rs.getBoolean("published")))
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
     * The Customer's Pending Order before its deadline at {@code now}, if any. It occupies the
     * Customer's one reservation slot just as the Hold it was checked out from did.
     */
    private Optional<Long> pendingOrder(long customer, Instant now) {
        return jdbc.sql("select id from customer_order where customer_id = ? and status = 'PENDING' and deadline > ?")
                .params(customer, Timestamp.from(now))
                .query(Long.class)
                .optional();
    }

    /**
     * The ShowSeats among {@code ids} that are Sold or reserved at {@code now} by an active Hold
     * (not cancelled, before its deadline, not checked out) or a Pending Order before its deadline.
     * The Hold {@code ignoredHold}, when not null, does not count: its seats are being replaced.
     */
    private List<SeatRef> unavailable(List<Long> ids, Instant now, Long ignoredHold) {
        return jdbc.sql("""
                        select ss.id, st.label
                        from show_seat ss
                        join seat st on st.id = ss.seat_id
                        where ss.id = any(:ids)
                          and (ss.status = 'SOLD'
                               or exists (
                                   select 1 from hold_show_seat hs join hold h on h.id = hs.hold_id
                                   where hs.show_seat_id = ss.id and h.status = 'ACTIVE' and h.deadline > :now
                                     and h.id is distinct from :ignoredHold
                                     and not exists (select 1 from customer_order o where o.hold_id = h.id))
                               or exists (
                                   select 1 from order_show_seat os join customer_order o on o.id = os.order_id
                                   where os.show_seat_id = ss.id and o.status = 'PENDING' and o.deadline > :now))
                        order by st.row_label, st.seat_number""")
                .param("ids", ids.toArray(Long[]::new))
                .param("now", Timestamp.from(now))
                .param("ignoredHold", ignoredHold, Types.BIGINT)
                .query((rs, row) -> new SeatRef(rs.getLong("id"), rs.getString("label")))
                .list();
    }

    /** The Clock to the microsecond, which is what PostgreSQL stores, so stored and returned times agree. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private Optional<HoldView> view(long customer, long hold, Instant now) {
        return jdbc.sql("""
                        select h.id, h.revision, h.status, h.deadline, s.id as show_id, e.name as event_name,
                               v.name as venue_name, v.time_zone, s.starts_at, s.ends_at, o.id as order_id
                        from hold h
                        left join customer_order o on o.hold_id = h.id
                        join show s on s.id = h.show_id
                        join event e on e.id = s.event_id
                        join venue v on v.id = s.venue_id
                        where h.id = ? and h.customer_id = ?""")
                .params(hold, customer)
                .query((rs, row) -> {
                    Instant deadline = rs.getTimestamp("deadline").toInstant();
                    Long order = rs.getObject("order_id", Long.class);
                    HoldStatus status = order != null ? HoldStatus.CHECKED_OUT : status(rs.getString("status"), deadline, now);
                    return new HoldView(rs.getLong("id"), rs.getInt("revision"), status, deadline, now,
                            new ShowRef(rs.getLong("show_id"), rs.getString("event_name"), rs.getString("venue_name"),
                                    rs.getString("time_zone"), rs.getTimestamp("starts_at").toInstant(),
                                    rs.getTimestamp("ends_at").toInstant()),
                            seats(hold), order);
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

    private record LockedSeat(long id, long showId, boolean published) {
    }
}

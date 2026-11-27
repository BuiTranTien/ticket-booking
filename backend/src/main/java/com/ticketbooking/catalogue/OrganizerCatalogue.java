package com.ticketbooking.catalogue;

import com.ticketbooking.audit.AuditAction;
import com.ticketbooking.audit.AuditLog;
import com.ticketbooking.audit.AuditTarget;
import com.ticketbooking.image.ImageStore;
import com.ticketbooking.image.UploadedImage;
import com.ticketbooking.shared.web.Conflict;
import com.ticketbooking.shared.web.NotFound;
import com.ticketbooking.shared.web.RejectedFields;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An Organizer's changes to its own Events and Shows (ADR 0007). Every change runs in one
 * transaction with its Audit Entry (ADR 0006): a change that commits has exactly one entry, one
 * that fails has none, and a request that would change nothing writes nothing. Another
 * Organizer's Event or Show is {@link NotFound}, exactly as one that does not exist (ADR 0002).
 *
 * <p>Events are never deleted. A Show may be changed or removed only until its first Hold, which
 * {@code show.first_held_at} records for good. Concurrency: every change locks its Event row
 * first; a change to a Show then locks its ShowSeat rows in id order, then the Show row. Acquiring
 * or replacing a Hold share-locks the Events, then locks the ShowSeat rows it takes and marks the
 * Show held while it still holds them, so the two queue up in the same order: a change that waited
 * for a Hold sees the Show marked, a Hold that waited for a change sees the changed or removed
 * ShowSeats, and a Hold that waited for an unpublish sees the Event a Draft.
 */
@Component
class OrganizerCatalogue {

    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String EXCLUSION_VIOLATION = "23P01";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Catalogue catalogue;
    private final AuditLog audit;
    private final ImageStore images;
    private final Clock clock;

    OrganizerCatalogue(JdbcClient jdbc, TransactionTemplate transaction, Catalogue catalogue, AuditLog audit,
                       ImageStore images, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.catalogue = catalogue;
        this.audit = audit;
        this.images = images;
        this.clock = clock;
    }

    /** What an Organizer sets on an Event. A Draft may lack its description and Genre; {@code description} is never null. */
    record EventDetails(String name, String description, Genre genre) {
    }

    /** What an Organizer sets on a Show: its Venue, its times local to that Venue, and its category prices. */
    record ShowDetails(long venueId, LocalDateTime startsAt, LocalDateTime endsAt, CategoryPrices prices) {
    }

    /** A new Draft Event owned by {@code organizer}; returns its id. */
    long createEvent(long organizer, EventDetails details) {
        return inTransaction(() -> {
            long event = catalogue.createEvent(organizer, details.name(), details.description(), details.genre(), null,
                    EventStatus.DRAFT);
            audit.record(organizer, AuditAction.EVENT_CREATED, AuditTarget.EVENT, event,
                    "Created Draft " + quoted(details.name()) + describe(details));
            return event;
        });
    }

    /** Changes the Event's name, description and Genre; a Published Event must keep all three. */
    void updateEvent(long organizer, long event, EventDetails details) {
        inTransaction(() -> {
            LockedEvent current = lockEvent(organizer, event);
            if (current.status() == EventStatus.PUBLISHED) {
                if (details.description().isBlank()) {
                    throw new RejectedFields("description", "is required while the Event is Published");
                }
                if (details.genre() == null) {
                    throw new RejectedFields("genre", "is required while the Event is Published");
                }
            }
            List<String> changes = new ArrayList<>();
            change(changes, "name", current.name(), details.name());
            change(changes, "description", current.description(), details.description());
            change(changes, "genre", current.genre(), details.genre());
            if (!changes.isEmpty()) {
                jdbc.sql("update event set name = ?, description = ?, genre = ? where id = ?")
                        .params(details.name(), details.description(),
                                details.genre() == null ? null : details.genre().name(), event)
                        .update();
                audit.record(organizer, AuditAction.EVENT_UPDATED, AuditTarget.EVENT, event, String.join("; ", changes));
            }
            return null;
        });
    }

    /**
     * Stores {@code image} and makes it the Event's image. The file is stored
     * before the Event changes, so a failed change can leave an unused file but never an Event
     * pointing at a missing one.
     */
    void changeImage(long organizer, long event, UploadedImage image) {
        if (!owns(organizer, event)) {
            throw new NotFound();
        }
        String url = images.store(image);
        inTransaction(() -> {
            LockedEvent current = lockEvent(organizer, event);
            jdbc.sql("update event set image_url = ? where id = ?").params(url, event).update();
            audit.record(organizer, AuditAction.EVENT_IMAGE_CHANGED, AuditTarget.EVENT, event,
                    "image: " + (current.imageUrl() == null ? "none" : current.imageUrl()) + " → " + url);
            return null;
        });
    }

    /**
     * Publishes the Event if it has a name, description, Genre and a Show that has not started;
     * otherwise a {@link Conflict} naming what it lacks. Publishing a Published Event changes nothing.
     */
    void publish(long organizer, long event) {
        inTransaction(() -> {
            LockedEvent current = lockEvent(organizer, event);
            if (current.status() == EventStatus.PUBLISHED) {
                return null;
            }
            List<String> missing = missingForPublishing(jdbc, event, clock.instant());
            if (!missing.isEmpty()) {
                throw new Conflict("The Event cannot be published without " + String.join(", ", missing) + ".");
            }
            jdbc.sql("update event set status = 'PUBLISHED' where id = ?").param(event).update();
            audit.record(organizer, AuditAction.EVENT_PUBLISHED, AuditTarget.EVENT, event, "Published");
            return null;
        });
    }

    /**
     * Returns the Event to Draft: it leaves the catalogue and no new Hold can be acquired for its
     * Shows, while existing Holds and Pending Orders keep their deadlines. Unpublishing a Draft
     * changes nothing.
     */
    void unpublish(long organizer, long event) {
        inTransaction(() -> {
            LockedEvent current = lockEvent(organizer, event);
            if (current.status() == EventStatus.DRAFT) {
                return null;
            }
            jdbc.sql("update event set status = 'DRAFT' where id = ?").param(event).update();
            audit.record(organizer, AuditAction.EVENT_UNPUBLISHED, AuditTarget.EVENT, event, "Unpublished");
            return null;
        });
    }

    /** A new Show of the Event with one ShowSeat per Seat of its Venue (ADR 0001); returns its id. */
    long createShow(long organizer, long event, ShowDetails details) {
        return inTransaction(() -> {
            lockEvent(organizer, event);
            Schedule schedule = schedule(details);
            long show = withoutOverlap(() -> catalogue.createShow(event, details.venueId(), schedule.startsAt(),
                    schedule.endsAt(), details.prices()));
            audit.record(organizer, AuditAction.SHOW_CREATED, AuditTarget.SHOW, show,
                    "Created Show of Event " + event + ": " + describe(schedule, details.prices()));
            return show;
        });
    }

    /** Changes the Show's Venue, times or prices, which only a Show that has never been held allows. */
    void updateShow(long organizer, long show, ShowDetails details) {
        inTransaction(() -> {
            LockedShow current = lockUnheldShow(organizer, show);
            Schedule schedule = schedule(details);
            List<String> changes = new ArrayList<>();
            if (current.venueId() != details.venueId()) {
                changes.add("venue: " + display(current.schedule().venueName()) + " → " + display(schedule.venueName()));
            }
            if (!current.schedule().startsAt().equals(schedule.startsAt())) {
                changes.add("starts: " + current.schedule().localStartsAt() + " → " + schedule.localStartsAt());
            }
            if (!current.schedule().endsAt().equals(schedule.endsAt())) {
                changes.add("ends: " + current.schedule().localEndsAt() + " → " + schedule.localEndsAt());
            }
            change(changes, "Standard price", current.prices().standard(), details.prices().standard());
            change(changes, "Premium price", current.prices().premium(), details.prices().premium());
            if (changes.isEmpty()) {
                return null;
            }
            withoutOverlap(() -> jdbc.sql("update show set venue_id = ?, starts_at = ?, ends_at = ? where id = ?")
                    .params(details.venueId(), Timestamp.from(schedule.startsAt()), Timestamp.from(schedule.endsAt()), show)
                    .update());
            if (current.venueId() != details.venueId()) {
                jdbc.sql("delete from show_seat where show_id = ?").param(show).update();
                catalogue.createShowSeats(show, details.venueId(), details.prices());
            } else {
                jdbc.sql("""
                                update show_seat ss
                                set price = case st.category when 'PREMIUM' then :premium else :standard end
                                from seat st
                                where st.id = ss.seat_id and ss.show_id = :show""")
                        .param("premium", details.prices().premium())
                        .param("standard", details.prices().standard())
                        .param("show", show)
                        .update();
            }
            audit.record(organizer, AuditAction.SHOW_UPDATED, AuditTarget.SHOW, show, String.join("; ", changes));
            return null;
        });
    }

    /** Removes the Show and its ShowSeats, which only a Show that has never been held allows. */
    void removeShow(long organizer, long show) {
        inTransaction(() -> {
            LockedShow current = lockUnheldShow(organizer, show);
            jdbc.sql("delete from show_seat where show_id = ?").param(show).update();
            jdbc.sql("delete from show where id = ?").param(show).update();
            audit.record(organizer, AuditAction.SHOW_REMOVED, AuditTarget.SHOW, show,
                    "Removed Show of Event " + current.eventId() + ": " + describe(current.schedule(), current.prices()));
            return null;
        });
    }

    /**
     * What the Event still lacks to be published, in words; empty if it may be published at
     * {@code now}. Shared with the Organizer's view of the Event.
     */
    static List<String> missingForPublishing(JdbcClient jdbc, long event, Instant now) {
        return jdbc.sql("""
                        select btrim(name) <> '' as named, btrim(description) <> '' as described,
                               genre is not null as classified,
                               exists (select 1 from show s where s.event_id = e.id and s.starts_at > :now) as upcoming
                        from event e where e.id = :event""")
                .param("event", event)
                .param("now", Timestamp.from(now))
                .query((rs, row) -> {
                    List<String> missing = new ArrayList<>();
                    if (!rs.getBoolean("named")) {
                        missing.add("a name");
                    }
                    if (!rs.getBoolean("described")) {
                        missing.add("a description");
                    }
                    if (!rs.getBoolean("classified")) {
                        missing.add("a Genre");
                    }
                    if (!rs.getBoolean("upcoming")) {
                        missing.add("a Show that has not started");
                    }
                    return List.copyOf(missing);
                })
                .single();
    }

    private boolean owns(long organizer, long event) {
        return jdbc.sql("select exists (select 1 from event where id = ? and organizer_id = ?)")
                .params(event, organizer).query(Boolean.class).single();
    }

    private LockedEvent lockEvent(long organizer, long event) {
        return jdbc.sql("""
                        select name, description, genre, image_url, status from event
                        where id = ? and organizer_id = ? for no key update""")
                .params(event, organizer)
                .query((rs, row) -> new LockedEvent(rs.getString("name"), rs.getString("description"),
                        genre(rs.getString("genre")), rs.getString("image_url"),
                        EventStatus.valueOf(rs.getString("status"))))
                .optional()
                .orElseThrow(NotFound::new);
    }

    /**
     * Locks the Organizer's Show, in the order the class comment gives, and refuses it with a
     * {@link Conflict} if it has ever been held.
     */
    private LockedShow lockUnheldShow(long organizer, long show) {
        long event = jdbc.sql("""
                        select e.id from show s join event e on e.id = s.event_id
                        where s.id = ? and e.organizer_id = ? for no key update of e""")
                .params(show, organizer)
                .query(Long.class)
                .optional()
                .orElseThrow(NotFound::new);
        jdbc.sql("select id from show_seat where show_id = ? order by id for update").param(show).query(Long.class).list();
        boolean held = jdbc.sql("select first_held_at is not null from show where id = ? for update")
                .param(show).query(Boolean.class).single();
        if (held) {
            throw new Conflict("The Show has been held, so it can no longer be changed or removed.");
        }
        return jdbc.sql("""
                        select s.venue_id, v.name as venue_name, v.time_zone, s.starts_at, s.ends_at,
                               max(ss.price) filter (where st.category = 'STANDARD') as standard_price,
                               max(ss.price) filter (where st.category = 'PREMIUM') as premium_price
                        from show s
                        join venue v on v.id = s.venue_id
                        join show_seat ss on ss.show_id = s.id
                        join seat st on st.id = ss.seat_id
                        where s.id = ?
                        group by s.id, v.id""")
                .param(show)
                .query((rs, row) -> {
                    ZoneId zone = ZoneId.of(rs.getString("time_zone"));
                    Instant startsAt = rs.getTimestamp("starts_at").toInstant();
                    Instant endsAt = rs.getTimestamp("ends_at").toInstant();
                    return new LockedShow(event, rs.getLong("venue_id"),
                            new Schedule(rs.getString("venue_name"), startsAt, endsAt,
                                    LocalDateTime.ofInstant(startsAt, zone), LocalDateTime.ofInstant(endsAt, zone)),
                            new CategoryPrices(rs.getLong("standard_price"), rs.getLong("premium_price")));
                })
                .single();
    }

    /**
     * The instants of the Show's local times at its Venue. Refuses an unknown Venue, a Show that
     * would not end after it starts, and one that would not start in the future.
     */
    private Schedule schedule(ShowDetails details) {
        Optional<Venue> venue = jdbc.sql("select name, time_zone from venue where id = ?")
                .param(details.venueId())
                .query((rs, row) -> new Venue(rs.getString("name"), ZoneId.of(rs.getString("time_zone"))))
                .optional();
        if (venue.isEmpty()) {
            throw new RejectedFields("venueId", "is not a Venue");
        }
        ZoneId zone = venue.get().timeZone();
        Instant startsAt = details.startsAt().atZone(zone).toInstant();
        Instant endsAt = details.endsAt().atZone(zone).toInstant();
        if (!endsAt.isAfter(startsAt)) {
            throw new RejectedFields("endsAt", "must be after the start");
        }
        if (!startsAt.isAfter(clock.instant())) {
            throw new RejectedFields("startsAt", "must be in the future");
        }
        return new Schedule(venue.get().name(), startsAt, endsAt, details.startsAt(), details.endsAt());
    }

    /** Runs {@code change}, turning an overlap with another Show at the Venue into a {@link Conflict}. */
    private static <T> T withoutOverlap(Supplier<T> change) {
        try {
            return change.get();
        } catch (DataIntegrityViolationException e) {
            if (e.getMostSpecificCause() instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState())) {
                throw new Conflict("Another Show at this Venue overlaps these times.");
            }
            throw e;
        }
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }

    private static void change(List<String> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changes.add(field + ": " + display(before) + " → " + display(after));
        }
    }

    private static String display(Object value) {
        if (value == null) {
            return "none";
        }
        return value instanceof String text ? quoted(text) : value.toString();
    }

    private static String quoted(String text) {
        return "\"" + text + "\"";
    }

    private static String describe(EventDetails details) {
        return details.genre() == null ? "" : " (" + details.genre() + ")";
    }

    private static String describe(Schedule schedule, CategoryPrices prices) {
        return schedule.venueName() + ", " + LOCAL_TIME.format(schedule.localStartsAt()) + " to "
                + LOCAL_TIME.format(schedule.localEndsAt()) + ", Standard " + prices.standard() + " VND, Premium "
                + prices.premium() + " VND";
    }

    private static Genre genre(String stored) {
        return stored == null ? null : Genre.valueOf(stored);
    }

    private record LockedEvent(String name, String description, Genre genre, String imageUrl, EventStatus status) {
    }

    private record LockedShow(long eventId, long venueId, Schedule schedule, CategoryPrices prices) {
    }

    private record Schedule(String venueName, Instant startsAt, Instant endsAt, LocalDateTime localStartsAt,
                            LocalDateTime localEndsAt) {
    }

    private record Venue(String name, ZoneId timeZone) {
    }
}

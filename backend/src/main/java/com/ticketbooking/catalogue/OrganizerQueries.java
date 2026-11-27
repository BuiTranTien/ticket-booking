package com.ticketbooking.catalogue;

import com.ticketbooking.catalogue.CatalogueView.Prices;
import com.ticketbooking.catalogue.CatalogueView.VenueRef;
import com.ticketbooking.catalogue.OrganizerView.EventDetail;
import com.ticketbooking.catalogue.OrganizerView.EventListItem;
import com.ticketbooking.catalogue.OrganizerView.EventRevenue;
import com.ticketbooking.catalogue.OrganizerView.ShowItem;
import com.ticketbooking.catalogue.OrganizerView.ShowRevenue;
import com.ticketbooking.catalogue.OrganizerView.VenueOption;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads an Organizer's own Events, Shows and Event Revenue (ADR 0007). Every lookup is by id and
 * Organizer together, so another Organizer's Event is empty, exactly as one that does not exist.
 */
@Component
class OrganizerQueries {

    private final JdbcClient jdbc;
    private final Clock clock;

    OrganizerQueries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The Organizer's Events, Drafts included, newest first. */
    List<EventListItem> events(long organizer) {
        return jdbc.sql("""
                        select e.id, e.name, e.genre, e.status, e.image_url, count(s.id) as show_count,
                               min(s.starts_at) as first_starts_at, max(s.ends_at) as last_ends_at
                        from event e
                        left join show s on s.event_id = e.id
                        where e.organizer_id = ?
                        group by e.id
                        order by e.id desc""")
                .param(organizer)
                .query((rs, row) -> new EventListItem(rs.getLong("id"), rs.getString("name"), genre(rs),
                        EventStatus.valueOf(rs.getString("status")), rs.getString("image_url"), rs.getInt("show_count"),
                        instant(rs, "first_starts_at"), instant(rs, "last_ends_at")))
                .list();
    }

    /** The Organizer's Event with all its Shows, or empty if it owns no such Event. */
    Optional<EventDetail> event(long organizer, long event) {
        Instant now = clock.instant();
        return jdbc.sql("select id, name, description, genre, image_url, status from event where id = ? and organizer_id = ?")
                .params(event, organizer)
                .query((rs, row) -> new EventDetail(rs.getLong("id"), rs.getString("name"), rs.getString("description"),
                        genre(rs), rs.getString("image_url"), EventStatus.valueOf(rs.getString("status")), false,
                        List.of(), List.of()))
                .optional()
                .map(found -> {
                    List<String> missing = OrganizerCatalogue.missingForPublishing(jdbc, event, now);
                    return new EventDetail(found.id(), found.name(), found.description(), found.genre(),
                            found.imageUrl(), found.status(), missing.isEmpty(), missing, shows(event, now));
                });
    }

    /** The Venues a Show can be scheduled at, by name. */
    List<VenueOption> venues() {
        return jdbc.sql("""
                        select v.id, v.name, v.city, v.address, v.time_zone,
                               count(*) filter (where st.category = 'STANDARD') as standard_seats,
                               count(*) filter (where st.category = 'PREMIUM') as premium_seats
                        from venue v join seat st on st.venue_id = v.id
                        group by v.id
                        order by v.name""")
                .query((rs, row) -> new VenueOption(rs.getLong("id"), rs.getString("name"), rs.getString("city"),
                        rs.getString("address"), rs.getString("time_zone"), rs.getInt("standard_seats"),
                        rs.getInt("premium_seats")))
                .list();
    }

    /**
     * Event Revenue (glossary) of the Organizer's Event, per Show in start order: the totals of its
     * Paid Orders, with the ShowSeats they bought out of the Show's capacity. Pending, Expired and
     * Cancelled Orders never count, and nothing says who the Customers are.
     */
    Optional<EventRevenue> revenue(long organizer, long event) {
        Optional<String> name = jdbc.sql("select name from event where id = ? and organizer_id = ?")
                .params(event, organizer).query(String.class).optional();
        return name.map(eventName -> {
            List<ShowRevenue> shows = jdbc.sql("""
                            select s.id, s.starts_at, s.ends_at, v.id as venue_id, v.name as venue_name,
                                   v.city as venue_city, v.address as venue_address, v.time_zone as venue_time_zone,
                                   (select count(*) from show_seat ss where ss.show_id = s.id) as capacity,
                                   coalesce(paid.revenue, 0) as revenue, coalesce(paid.tickets_sold, 0) as tickets_sold
                            from show s
                            join venue v on v.id = s.venue_id
                            left join lateral (
                                select sum(o.total) as revenue,
                                       sum((select count(*) from order_show_seat os where os.order_id = o.id)) as tickets_sold
                                from customer_order o join hold h on h.id = o.hold_id
                                where h.show_id = s.id and o.status = 'PAID'
                            ) paid on true
                            where s.event_id = ?
                            order by s.starts_at, s.id""")
                    .param(event)
                    .query((rs, row) -> new ShowRevenue(rs.getLong("id"), CatalogueQueries.venue(rs),
                            instant(rs, "starts_at"), instant(rs, "ends_at"), rs.getLong("revenue"),
                            rs.getInt("tickets_sold"), rs.getInt("capacity")))
                    .list();
            return new EventRevenue(event, eventName, "VND", shows.stream().mapToLong(ShowRevenue::revenue).sum(),
                    shows.stream().mapToInt(ShowRevenue::ticketsSold).sum(),
                    shows.stream().mapToInt(ShowRevenue::capacity).sum(), shows);
        });
    }

    private List<ShowItem> shows(long event, Instant now) {
        return jdbc.sql("""
                        select s.id, s.starts_at, s.ends_at, s.first_held_at, v.id as venue_id, v.name as venue_name,
                               v.city as venue_city, v.address as venue_address, v.time_zone as venue_time_zone,
                               count(ss.id) as capacity,
                               max(ss.price) filter (where st.category = 'STANDARD') as standard_price,
                               max(ss.price) filter (where st.category = 'PREMIUM') as premium_price
                        from show s
                        join venue v on v.id = s.venue_id
                        join show_seat ss on ss.show_id = s.id
                        join seat st on st.id = ss.seat_id
                        where s.event_id = ?
                        group by s.id, v.id
                        order by s.starts_at, s.id""")
                .param(event)
                .query((rs, row) -> {
                    VenueRef venue = CatalogueQueries.venue(rs);
                    ZoneId zone = ZoneId.of(venue.timeZone());
                    Instant startsAt = instant(rs, "starts_at");
                    Instant endsAt = instant(rs, "ends_at");
                    return new ShowItem(rs.getLong("id"), venue, startsAt, endsAt, LocalDateTime.ofInstant(startsAt, zone),
                            LocalDateTime.ofInstant(endsAt, zone), SalesCutoff.salesOpen(startsAt, now),
                            rs.getTimestamp("first_held_at") == null,
                            new Prices(rs.getLong("standard_price"), rs.getLong("premium_price")), rs.getInt("capacity"));
                })
                .list();
    }

    private static Genre genre(ResultSet rs) throws SQLException {
        String genre = rs.getString("genre");
        return genre == null ? null : Genre.valueOf(genre);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}

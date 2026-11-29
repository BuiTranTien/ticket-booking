package com.ticketbooking.catalogue;

import com.ticketbooking.catalogue.CatalogueView.EventPage;
import com.ticketbooking.catalogue.CatalogueView.EventRef;
import com.ticketbooking.catalogue.CatalogueView.EventSummary;
import com.ticketbooking.catalogue.CatalogueView.Prices;
import com.ticketbooking.catalogue.CatalogueView.ShowDetail;
import com.ticketbooking.catalogue.CatalogueView.ShowSeatView;
import com.ticketbooking.catalogue.CatalogueView.ShowSummary;
import com.ticketbooking.catalogue.CatalogueView.VenueRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Component;

/** Reads the public catalogue: Events, Shows and seat maps with current availability. */
@Component
class CatalogueQueries {

    /** Shows joined to their Event and Venue, as {@code s}, {@code e} and {@code v}. */
    private static final String FROM_SHOWS = """
            from show s
            join event e on e.id = s.event_id
            join venue v on v.id = s.venue_id
            """;

    /** Shows with their Event, Venue and category prices; every ShowSeat of a category has the same price. */
    private static final String SHOWS = """
            select s.id, s.starts_at, s.ends_at, e.id as event_id, e.name as event_name,
                   e.description as event_description, e.genre as event_genre, e.image_url as event_image_url,
                   v.id as venue_id, v.name as venue_name, v.city as venue_city, v.address as venue_address,
                   v.time_zone as venue_time_zone,
                   max(ss.price) filter (where st.category = 'STANDARD') as standard_price,
                   max(ss.price) filter (where st.category = 'PREMIUM') as premium_price
            """ + FROM_SHOWS + """
            join show_seat ss on ss.show_id = s.id
            join seat st on st.id = ss.seat_id
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    CatalogueQueries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * The page of Published Events that match {@code search} and still have a Show that has not
     * ended, ordered by their first such Show. Each lists only its Shows that have not ended and
     * match the search's city and dates; a started Show stays listed, closed for sales, until it
     * ends. The Past Events, whose Shows have all ended, are gone.
     */
    EventPage events(EventSearch search) {
        Instant now = clock.instant();
        ShowFilter filter = new ShowFilter(search, now);
        long total = filter.bind(jdbc.sql("select count(distinct s.event_id) " + FROM_SHOWS + "where " + filter.where()))
                .query(Long.class).single();
        List<Long> eventIds = filter.bind(jdbc.sql("select s.event_id " + FROM_SHOWS + "where " + filter.where() + """

                        group by s.event_id
                        order by min(s.starts_at), s.event_id
                        limit :limit offset :offset"""))
                .param("limit", search.size())
                .param("offset", (long) search.page() * search.size())
                .query(Long.class).list();
        long totalPages = (total + search.size() - 1) / search.size();
        return new EventPage(summaries(eventIds, filter, now), search.page(), search.size(), total, totalPages);
    }

    /**
     * The Published Event {@code eventId} with its Shows that have not ended and match {@code search},
     * exactly as {@link #events} lists it. Empty for a Draft Event, as for one that does not exist,
     * and for an Event none of whose Shows match.
     */
    Optional<EventSummary> event(long eventId, EventSearch search) {
        Instant now = clock.instant();
        return summaries(List.of(eventId), new ShowFilter(search, now), now).stream().findFirst();
    }

    /** The cities of the Venues, for the catalogue's city filter. */
    List<String> cities() {
        return jdbc.sql("select distinct city from venue order by city").query(String.class).list();
    }

    /**
     * The Events {@code eventIds}, in that order, each with its Shows that {@code filter} covers;
     * an Event with no such Show is left out.
     */
    private List<EventSummary> summaries(List<Long> eventIds, ShowFilter filter, Instant now) {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        Map<Long, EventSummary> events = new HashMap<>();
        Map<Long, List<ShowSummary>> shows = new HashMap<>();
        filter.bind(jdbc.sql(SHOWS + "where " + filter.where() + """

                        and e.id = any(:events)
                        group by s.id, e.id, v.id
                        order by s.starts_at, s.id"""))
                .param("events", eventIds.toArray(Long[]::new))
                .query((rs, row) -> {
                    long event = rs.getLong("event_id");
                    events.putIfAbsent(event, new EventSummary(event, rs.getString("event_name"),
                            rs.getString("event_description"), Genre.valueOf(rs.getString("event_genre")),
                            rs.getString("event_image_url"), List.of()));
                    Instant startsAt = rs.getTimestamp("starts_at").toInstant();
                    shows.computeIfAbsent(event, id -> new ArrayList<>()).add(new ShowSummary(rs.getLong("id"), startsAt,
                            rs.getTimestamp("ends_at").toInstant(), SalesCutoff.salesOpen(startsAt, now), venue(rs),
                            prices(rs)));
                    return null;
                })
                .list();
        return eventIds.stream().filter(events::containsKey).map(id -> events.get(id).withShows(shows.get(id))).toList();
    }

    /** The Show with its seat map; empty for a Draft Event's Show, exactly as for one that does not exist (ADR 0007). */
    Optional<ShowDetail> show(long id) {
        return show(id, "e.status = 'PUBLISHED'", Map.of());
    }

    /**
     * The Show with its seat map if {@code organizer} owns its Event, whether Draft or Published:
     * the Organizer's preview (ADR 0007). Empty for another Organizer's Show.
     */
    Optional<ShowDetail> organizersShow(long id, long organizer) {
        return show(id, "e.organizer_id = :organizer", Map.of("organizer", organizer));
    }

    /** The Show with its seat map, if its Event meets {@code condition} on {@code event e} with {@code parameters}. */
    private Optional<ShowDetail> show(long id, String condition, Map<String, Object> parameters) {
        Instant now = clock.instant();
        return jdbc.sql(SHOWS + "where s.id = :id and " + condition + """

                        group by s.id, e.id, v.id""")
                .param("id", id)
                .params(parameters)
                .query((rs, row) -> {
                    Instant startsAt = rs.getTimestamp("starts_at").toInstant();
                    return new ShowDetail(rs.getLong("id"),
                            new EventRef(rs.getLong("event_id"), rs.getString("event_name")), venue(rs), startsAt,
                            rs.getTimestamp("ends_at").toInstant(), SalesCutoff.salesOpen(startsAt, now), prices(rs), seats(id, now));
                })
                .optional();
    }

    /**
     * Every ShowSeat of the Show in seat-map order. A ShowSeat is unavailable while it is Sold or
     * reserved by an active Hold or Pending Order. Expiry takes effect at the deadline by the
     * application Clock, without cleanup, so reservations past their deadline no longer count.
     */
    private List<ShowSeatView> seats(long show, Instant now) {
        return jdbc.sql("""
                        select ss.id, st.label, st.row_label, st.seat_number, st.category, ss.price,
                               ss.status = 'AVAILABLE'
                               and not exists (
                                   select 1 from hold_show_seat hs join hold h on h.id = hs.hold_id
                                   where hs.show_seat_id = ss.id and h.status = 'ACTIVE' and h.deadline > :now
                                     and not exists (select 1 from customer_order o where o.hold_id = h.id))
                               and not exists (
                                   select 1 from order_show_seat os join customer_order o on o.id = os.order_id
                                   where os.show_seat_id = ss.id and o.status = 'PENDING' and o.deadline > :now)
                               as available
                        from show_seat ss
                        join seat st on st.id = ss.seat_id
                        where ss.show_id = :show
                        order by st.row_label, st.seat_number""")
                .param("show", show)
                .param("now", Timestamp.from(now))
                .query((rs, row) -> new ShowSeatView(rs.getLong("id"), rs.getString("label"), rs.getString("row_label"),
                        rs.getInt("seat_number"), SeatCategory.valueOf(rs.getString("category")), rs.getLong("price"),
                        rs.getBoolean("available")))
                .list();
    }

    /** The Venue in a row's {@code venue_*} columns: id, name, city, address and time zone. */
    static VenueRef venue(ResultSet rs) throws SQLException {
        return new VenueRef(rs.getLong("venue_id"), rs.getString("venue_name"), rs.getString("venue_city"),
                rs.getString("venue_address"), rs.getString("venue_time_zone"));
    }

    private static Prices prices(ResultSet rs) throws SQLException {
        return new Prices(rs.getLong("standard_price"), rs.getLong("premium_price"));
    }

    /**
     * Which Shows a search covers: those of Published Events that have not ended at {@code now}
     * and match every criterion the search gives. {@link #where} is a condition on {@code show s},
     * {@code event e} and {@code venue v}, whose named parameters {@link #bind} supplies.
     */
    private static final class ShowFilter {

        private final StringBuilder where = new StringBuilder("e.status = 'PUBLISHED' and s.ends_at > :now");
        private final Map<String, Object> parameters = new HashMap<>();

        ShowFilter(EventSearch search, Instant now) {
            parameters.put("now", Timestamp.from(now));
            if (search.keyword() != null) {
                and("(e.name ilike :pattern or e.description ilike :pattern)", "pattern",
                        "%" + escapeLike(search.keyword()) + "%");
            }
            if (search.genre() != null) {
                and("e.genre = :genre", "genre", search.genre().name());
            }
            if (search.city() != null) {
                and("v.city = :city", "city", search.city());
            }
            if (search.from() != null) {
                and("(s.starts_at at time zone v.time_zone)::date >= :from", "from", search.from());
            }
            if (search.to() != null) {
                and("(s.starts_at at time zone v.time_zone)::date <= :to", "to", search.to());
            }
        }

        private void and(String condition, String parameter, Object value) {
            where.append(" and ").append(condition);
            parameters.put(parameter, value);
        }

        String where() {
            return where.toString();
        }

        StatementSpec bind(StatementSpec statement) {
            return statement.params(parameters);
        }

        /** {@code text} to be matched literally by LIKE, whose escape character is the backslash. */
        private static String escapeLike(String text) {
            return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        }
    }
}

package com.ticketbooking.catalogue;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads the public catalogue: Events, Shows and seat maps with current availability. */
@Component
class CatalogueQueries {

    /** Shows with their Event, Venue and category prices; every ShowSeat of a category has the same price. */
    private static final String SHOWS = """
            select s.id, s.starts_at, s.ends_at, e.id as event_id, e.name as event_name,
                   v.id as venue_id, v.name as venue_name, v.time_zone as venue_time_zone,
                   max(ss.price) filter (where st.category = 'STANDARD') as standard_price,
                   max(ss.price) filter (where st.category = 'PREMIUM') as premium_price
            from show s
            join event e on e.id = s.event_id
            join venue v on v.id = s.venue_id
            join show_seat ss on ss.show_id = s.id
            join seat st on st.id = ss.seat_id
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    CatalogueQueries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    List<EventSummary> events() {
        Instant now = clock.instant();
        Map<Long, EventSummary> events = new LinkedHashMap<>();
        jdbc.sql(SHOWS + """
                        group by s.id, e.id, v.id
                        order by e.name, e.id, s.starts_at, s.id""")
                .query((rs, row) -> {
                    long eventId = rs.getLong("event_id");
                    EventSummary event = events.get(eventId);
                    if (event == null) {
                        event = new EventSummary(eventId, rs.getString("event_name"), new ArrayList<>());
                        events.put(eventId, event);
                    }
                    Instant startsAt = rs.getTimestamp("starts_at").toInstant();
                    event.shows().add(new ShowSummary(rs.getLong("id"), startsAt,
                            rs.getTimestamp("ends_at").toInstant(), SalesCutoff.salesOpen(startsAt, now), venue(rs), prices(rs)));
                    return event;
                })
                .list();
        return events.values().stream()
                .map(event -> new EventSummary(event.id(), event.name(), List.copyOf(event.shows())))
                .toList();
    }

    Optional<ShowDetail> show(long id) {
        Instant now = clock.instant();
        return jdbc.sql(SHOWS + """
                        where s.id = ?
                        group by s.id, e.id, v.id""")
                .param(id)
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

    private static VenueRef venue(ResultSet rs) throws SQLException {
        return new VenueRef(rs.getLong("venue_id"), rs.getString("venue_name"), rs.getString("venue_time_zone"));
    }

    private static Prices prices(ResultSet rs) throws SQLException {
        return new Prices(rs.getLong("standard_price"), rs.getLong("premium_price"));
    }
}

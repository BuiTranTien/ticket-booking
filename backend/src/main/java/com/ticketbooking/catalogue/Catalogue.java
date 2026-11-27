package com.ticketbooking.catalogue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Creates Venues, Events and Shows. Creating a Show establishes its whole ShowSeat inventory at
 * once (ADR 0001): one initially available ShowSeat per Seat of its Venue, with the Show's
 * category price copied onto it. Venue layouts are fixed; a Show's prices may change only until its
 * first Hold (ADR 0007).
 */
@Component
class Catalogue {

    private final JdbcClient jdbc;

    Catalogue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A Venue in {@code city} at the street {@code address}, with {@code rows} rows lettered from A,
     * each numbered from 1 to {@code seatsPerRow}; the first {@code premiumRows} rows are Premium and
     * the rest Standard.
     */
    long createVenue(String name, String city, String address, ZoneId timeZone, int rows, int seatsPerRow,
                     int premiumRows) {
        if (rows < 1 || rows > 26 || seatsPerRow < 1 || premiumRows < 0 || premiumRows > rows) {
            throw new IllegalArgumentException("Invalid Venue layout");
        }
        long venue = jdbc.sql("insert into venue (name, city, address, time_zone) values (?, ?, ?, ?) returning id")
                .params(name, city, address, timeZone.getId()).query(Long.class).single();
        jdbc.sql("""
                        insert into seat (venue_id, label, row_label, seat_number, category)
                        select :venue, chr(64 + r.pos) || n.num, chr(64 + r.pos), n.num,
                               case when r.pos <= :premiumRows then 'PREMIUM' else 'STANDARD' end
                        from generate_series(1, :rows) as r (pos)
                        cross join generate_series(1, :seatsPerRow) as n (num)
                        order by r.pos, n.num""")
                .param("venue", venue)
                .param("rows", rows)
                .param("seatsPerRow", seatsPerRow)
                .param("premiumRows", premiumRows)
                .update();
        return venue;
    }

    /**
     * An Event owned by {@code organizer}. {@code imageUrl} may be null: the catalogue then shows a
     * placeholder. {@code genre} may be null only for a Draft.
     */
    long createEvent(long organizer, String name, String description, Genre genre, String imageUrl,
                     EventStatus status) {
        return jdbc.sql("""
                        insert into event (organizer_id, name, description, genre, image_url, status)
                        values (?, ?, ?, ?, ?, ?) returning id""")
                .params(organizer, name, description, genre == null ? null : genre.name(), imageUrl, status.name())
                .query(Long.class).single();
    }

    /**
     * A Show of {@code event} at {@code venue} with its whole ShowSeat inventory. Fails with a
     * {@link org.springframework.dao.DataIntegrityViolationException} if it would overlap another
     * Show at that Venue.
     */
    long createShow(long event, long venue, Instant startsAt, Instant endsAt, CategoryPrices prices) {
        long show = jdbc.sql("insert into show (event_id, venue_id, starts_at, ends_at) values (?, ?, ?, ?) returning id")
                .params(event, venue, Timestamp.from(startsAt), Timestamp.from(endsAt))
                .query(Long.class).single();
        createShowSeats(show, venue, prices);
        return show;
    }

    /** One available ShowSeat of {@code show} per Seat of {@code venue}, priced by category. */
    void createShowSeats(long show, long venue, CategoryPrices prices) {
        jdbc.sql("""
                        insert into show_seat (show_id, seat_id, price)
                        select :show, id, case category when 'PREMIUM' then :premium else :standard end
                        from seat where venue_id = :venue
                        order by id""")
                .param("show", show)
                .param("venue", venue)
                .param("premium", prices.of(SeatCategory.PREMIUM))
                .param("standard", prices.of(SeatCategory.STANDARD))
                .update();
    }
}

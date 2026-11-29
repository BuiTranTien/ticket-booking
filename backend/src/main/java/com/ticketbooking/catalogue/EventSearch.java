package com.ticketbooking.catalogue;

import java.time.LocalDate;

/**
 * What a visitor searches the catalogue by. Every criterion is optional; together they narrow the
 * list. {@code keyword} matches an Event's name or description, ignoring case. {@code city} and
 * the date range {@code from} to {@code to} (both included) apply to Shows, by the Show's date in
 * its Venue's time zone: an Event matches when one of its Shows does. {@code page} counts from 0.
 */
record EventSearch(String keyword, Genre genre, String city, LocalDate from, LocalDate to, int page, int size) {

    EventSearch {
        keyword = blankToNull(keyword);
        city = blankToNull(city);
    }

    /** A search by these criteria alone, for one Event's Shows, which are not paged. */
    static EventSearch criteria(String keyword, Genre genre, String city, LocalDate from, LocalDate to) {
        return new EventSearch(keyword, genre, city, from, to, 0, 1);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}

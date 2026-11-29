package com.ticketbooking.catalogue;

import com.ticketbooking.catalogue.CatalogueView.EventPage;
import com.ticketbooking.catalogue.CatalogueView.EventSummary;
import com.ticketbooking.catalogue.CatalogueView.ShowDetail;
import com.ticketbooking.shared.web.BadRequest;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public discovery (ADR 0002): anyone may browse Events, Shows, prices and seat maps without signing in. */
@RestController
@RequestMapping("/api")
class CatalogueController {

    static final int MAX_PAGE_SIZE = 50;

    private final CatalogueQueries queries;

    CatalogueController(CatalogueQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/events")
    @Operation(summary = "A page of the Published Events that still have a Show that has not ended, by their first such "
            + "Show, each with its matching Shows: Venue, start and end time and category prices in VND")
    EventPage events(
            @Parameter(description = "Matches the Event's name or description, ignoring case")
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Genre genre,
            @Parameter(description = "A Venue's city, as listed by /api/cities")
            @RequestParam(required = false) String city,
            @Parameter(description = "Earliest Show date, in the Venue's time zone")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "Latest Show date, in the Venue's time zone, included")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Page number, from 0")
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        requireDateRange(from, to);
        return queries.events(new EventSearch(q, genre, city, from, to, page, size));
    }

    @GetMapping("/events/{eventId}")
    @Operation(summary = "A Published Event with its Shows that have not ended and match the search, as one item of "
            + "/api/events; Not Found for a Draft or unknown Event, and for one with no such Show")
    EventSummary event(
            @PathVariable long eventId,
            @Parameter(description = "Matches the Event's name or description, ignoring case")
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Genre genre,
            @Parameter(description = "A Venue's city, as listed by /api/cities")
            @RequestParam(required = false) String city,
            @Parameter(description = "Earliest Show date, in the Venue's time zone")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "Latest Show date, in the Venue's time zone, included")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        requireDateRange(from, to);
        return queries.event(eventId, EventSearch.criteria(q, genre, city, from, to)).orElseThrow(NotFound::new);
    }

    @GetMapping("/cities")
    @Operation(summary = "The cities that Venues are in, for filtering the Events")
    List<String> cities() {
        return queries.cities();
    }

    @GetMapping("/shows/{showId}")
    @Operation(summary = "A Show with its seat map: every ShowSeat's label, category, price and availability")
    ShowDetail show(@PathVariable long showId) {
        return queries.show(showId).orElseThrow(NotFound::new);
    }

    private static void requireDateRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new BadRequest("The date range ends before it starts.");
        }
    }
}

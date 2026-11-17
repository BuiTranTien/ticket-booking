package com.ticketbooking.catalogue;

import com.ticketbooking.catalogue.CatalogueView.EventSummary;
import com.ticketbooking.catalogue.CatalogueView.ShowDetail;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Public discovery (ADR 0002): anyone may browse Events, Shows, prices and seat maps without signing in. */
@RestController
@RequestMapping("/api")
class CatalogueController {

    private final CatalogueQueries queries;

    CatalogueController(CatalogueQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/events")
    @Operation(summary = "Every Event with its Shows, each with Venue, start and end time and category prices in VND")
    List<EventSummary> events() {
        return queries.events();
    }

    @GetMapping("/shows/{showId}")
    @Operation(summary = "A Show with its seat map: every ShowSeat's label, category, price and availability")
    ShowDetail show(@PathVariable long showId) {
        return queries.show(showId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Show not found"));
    }
}

package com.ticketbooking.catalogue;

import com.ticketbooking.catalogue.CatalogueView.ShowDetail;
import com.ticketbooking.catalogue.OrganizerCatalogue.EventDetails;
import com.ticketbooking.catalogue.OrganizerCatalogue.ShowDetails;
import com.ticketbooking.catalogue.OrganizerView.EventDetail;
import com.ticketbooking.catalogue.OrganizerView.EventListItem;
import com.ticketbooking.catalogue.OrganizerView.EventRevenue;
import com.ticketbooking.catalogue.OrganizerView.VenueOption;
import com.ticketbooking.identity.SignedInAccount;
import com.ticketbooking.image.UploadedImage;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The Organizer tools (ADR 0007), open only to Organizers (ADR 0006). An Organizer only ever sees or
 * changes the Events it owns and their Shows: another Organizer's answers Not Found, exactly as one
 * that does not exist (ADR 0002). Changes answer with the Event as it now is.
 */
@RestController
@RequestMapping("/api/organizer")
@SecurityRequirement(name = "bearer")
class OrganizerController {

    static final long MAX_PRICE = 100_000_000;

    private final OrganizerCatalogue catalogue;
    private final OrganizerQueries queries;
    private final CatalogueQueries catalogueQueries;

    OrganizerController(OrganizerCatalogue catalogue, OrganizerQueries queries, CatalogueQueries catalogueQueries) {
        this.catalogue = catalogue;
        this.queries = queries;
        this.catalogueQueries = catalogueQueries;
    }

    @GetMapping("/events")
    @Operation(summary = "The Organizer's own Events, Drafts included, newest first")
    List<EventListItem> events(@AuthenticationPrincipal SignedInAccount organizer) {
        return queries.events(organizer.id());
    }

    @PostMapping("/events")
    @Operation(summary = "Create a Draft Event; its description and Genre may be filled in before publishing")
    ResponseEntity<EventDetail> createEvent(@AuthenticationPrincipal SignedInAccount organizer,
                                            @Valid @RequestBody EventRequest request) {
        long event = catalogue.createEvent(organizer.id(), request.details());
        return ResponseEntity.created(URI.create("/api/organizer/events/" + event)).body(event(organizer, event));
    }

    @GetMapping("/events/{eventId}")
    @Operation(summary = "One of the Organizer's Events with all its Shows and what it still lacks to be published")
    EventDetail event(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId) {
        return queries.event(organizer.id(), eventId).orElseThrow(NotFound::new);
    }

    @PutMapping("/events/{eventId}")
    @Operation(summary = "Change the Event's name, description and Genre, at any time; a Published Event keeps all three")
    EventDetail updateEvent(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId,
                            @Valid @RequestBody EventRequest request) {
        catalogue.updateEvent(organizer.id(), eventId, request.details());
        return event(organizer, eventId);
    }

    @PostMapping(path = "/events/{eventId}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload the Event's image: a JPEG, PNG or WebP file of at most 5 MB, in the form field 'image'")
    EventDetail uploadImage(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId,
                            @RequestParam("image") MultipartFile image) {
        catalogue.changeImage(organizer.id(), eventId, UploadedImage.of(bytes(image)));
        return event(organizer, eventId);
    }

    @PostMapping("/events/{eventId}/publish")
    @Operation(summary = "Publish the Event: it needs a name, description, Genre and a Show that has not started")
    EventDetail publish(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId) {
        catalogue.publish(organizer.id(), eventId);
        return event(organizer, eventId);
    }

    @PostMapping("/events/{eventId}/unpublish")
    @Operation(summary = "Return the Event to Draft: no new Holds, while existing Holds and Pending Orders keep their deadlines")
    EventDetail unpublish(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId) {
        catalogue.unpublish(organizer.id(), eventId);
        return event(organizer, eventId);
    }

    @GetMapping("/events/{eventId}/revenue")
    @Operation(summary = "Event Revenue: the totals of its Paid Orders per Show, with tickets sold out of capacity")
    EventRevenue revenue(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId) {
        return queries.revenue(organizer.id(), eventId).orElseThrow(NotFound::new);
    }

    @PostMapping("/events/{eventId}/shows")
    @Operation(summary = "Schedule a Show of the Event at a Venue, times local to the Venue, creating one ShowSeat per Seat")
    ResponseEntity<EventDetail> createShow(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long eventId,
                                           @Valid @RequestBody ShowRequest request) {
        long show = catalogue.createShow(organizer.id(), eventId, request.details());
        return ResponseEntity.created(URI.create("/api/organizer/shows/" + show)).body(event(organizer, eventId));
    }

    @GetMapping("/shows/{showId}")
    @Operation(summary = "Preview one of the Organizer's Shows with its seat map, also while its Event is a Draft")
    ShowDetail show(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long showId) {
        return catalogueQueries.organizersShow(showId, organizer.id()).orElseThrow(NotFound::new);
    }

    @PutMapping("/shows/{showId}")
    @Operation(summary = "Change the Show's Venue, times or prices; refused from its first Hold on")
    EventDetail updateShow(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long showId,
                           @Valid @RequestBody ShowRequest request) {
        catalogue.updateShow(organizer.id(), showId, request.details());
        return event(organizer, show(organizer, showId).event().id());
    }

    @DeleteMapping("/shows/{showId}")
    @Operation(summary = "Remove the Show; refused from its first Hold on")
    EventDetail removeShow(@AuthenticationPrincipal SignedInAccount organizer, @PathVariable long showId) {
        long event = show(organizer, showId).event().id();
        catalogue.removeShow(organizer.id(), showId);
        return event(organizer, event);
    }

    @GetMapping("/venues")
    @Operation(summary = "The Venues a Show can be scheduled at")
    List<VenueOption> venues() {
        return queries.venues();
    }

    /** The uploaded file's bytes; Spring's multipart limit has already refused anything over 5 MB. */
    private static byte[] bytes(MultipartFile image) {
        try {
            return image.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Surrounding spaces are not part of a name or description; an absent description is empty. */
    record EventRequest(@NotBlank @Size(max = 200) String name, @Size(max = 5000) String description, Genre genre) {

        EventRequest {
            name = name == null ? null : name.strip();
            description = description == null ? "" : description.strip();
        }

        EventDetails details() {
            return new EventDetails(name, description, genre);
        }
    }

    /** {@code startsAt} and {@code endsAt} are local to the Venue, as its Shows are always shown. Prices in whole VND. */
    record ShowRequest(@NotNull Long venueId, @NotNull LocalDateTime startsAt, @NotNull LocalDateTime endsAt,
                       @NotNull @Positive @Max(MAX_PRICE) Long standardPrice,
                       @NotNull @Positive @Max(MAX_PRICE) Long premiumPrice) {

        ShowDetails details() {
            return new ShowDetails(venueId, startsAt, endsAt, new CategoryPrices(standardPrice, premiumPrice));
        }
    }
}

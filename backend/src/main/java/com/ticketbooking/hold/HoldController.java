package com.ticketbooking.hold;

import com.ticketbooking.hold.Holds.Acquisition;
import com.ticketbooking.hold.Holds.SeatRef;
import com.ticketbooking.identity.SignedInCustomer;
import com.ticketbooking.shared.web.ApiError;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in Customer's Hold (ADR 0003). The Customer always comes from the session, and a
 * Hold is looked up by its id and that Customer together, so another Customer's Hold is Not Found.
 */
@RestController
@RequestMapping("/api/holds")
@SecurityRequirement(name = "bearer")
class HoldController {

    private final Holds holds;

    HoldController(Holds holds) {
        this.holds = holds;
    }

    @PostMapping
    @Operation(summary = "Acquire a Hold on one to six ShowSeats of one Show for the Hold duration (five minutes by default), all or nothing")
    ResponseEntity<?> acquire(@Valid @RequestBody AcquireRequest request,
                              @AuthenticationPrincipal SignedInCustomer customer) {
        Acquisition acquisition = holds.acquire(customer.id(), request.requestId(), request.showSeatIds());
        return switch (acquisition) {
            case Acquisition.Acquired(HoldView hold) ->
                    ResponseEntity.created(URI.create("/api/holds/" + hold.id())).body(hold);
            case Acquisition.Retried(HoldView hold) -> ResponseEntity.ok(hold);
            case Acquisition.RequestReused() -> ApiError.response(HttpStatus.UNPROCESSABLE_CONTENT,
                    "This request was already used to hold other seats. Start a new acquisition.");
            case Acquisition.SeatsUnavailable(List<SeatRef> seats) -> conflict(new SeatsUnavailableError(
                    HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(),
                    "Some of these seats are no longer available: "
                            + seats.stream().map(SeatRef::label).collect(Collectors.joining(", ")) + ".",
                    "SEATS_UNAVAILABLE", seats));
            case Acquisition.HoldExists(HoldView hold) -> conflict(new HoldExistsError(
                    HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(),
                    "You already have a Hold. Cancel it before holding other seats.", "HOLD_EXISTS", hold));
            case Acquisition.Invalid(String message) -> ApiError.response(HttpStatus.BAD_REQUEST, message);
        };
    }

    @GetMapping("/current")
    @Operation(summary = "The signed-in Customer's active Hold with its deadline, or 204 No Content if there is none")
    ResponseEntity<HoldView> current(@AuthenticationPrincipal SignedInCustomer customer) {
        return holds.current(customer.id()).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/{holdId}")
    @Operation(summary = "One of the signed-in Customer's Holds in its current state: active, cancelled or expired")
    HoldView hold(@PathVariable long holdId, @AuthenticationPrincipal SignedInCustomer customer) {
        return holds.find(customer.id(), holdId).orElseThrow(NotFound::new);
    }

    @PostMapping("/{holdId}/cancel")
    @Operation(summary = "Cancel a Hold and release its ShowSeats at once; a cancelled or expired Hold is returned unchanged")
    HoldView cancel(@PathVariable long holdId, @AuthenticationPrincipal SignedInCustomer customer) {
        return holds.cancel(customer.id(), holdId).orElseThrow(NotFound::new);
    }

    /** Nothing changed: the Customer must cancel {@code hold} first. */
    record HoldExistsError(int status, String error, String message, String reason, HoldView hold) {
    }

    private static ResponseEntity<?> conflict(Object body) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Nothing was reserved; {@code unavailableShowSeats} are the requested seats someone else has. */
    record SeatsUnavailableError(int status, String error, String message, String reason,
                                 List<SeatRef> unavailableShowSeats) {
    }

    /**
     * {@code requestId} identifies this acquisition: send the same one again to retry it after a
     * lost response, and a new one for each new acquisition.
     */
    record AcquireRequest(@NotNull UUID requestId, @NotNull List<@NotNull Long> showSeatIds) {
    }
}

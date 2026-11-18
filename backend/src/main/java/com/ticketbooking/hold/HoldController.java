package com.ticketbooking.hold;

import com.ticketbooking.hold.Holds.Acquisition;
import com.ticketbooking.hold.Holds.Cancellation;
import com.ticketbooking.hold.Holds.Replacement;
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
            case Acquisition.SeatsUnavailable(List<SeatRef> seats) -> conflict(seatsUnavailable(seats));
            case Acquisition.HoldExists(HoldView hold) -> conflict(holdConflict(
                    "You already have a Hold. Cancel it before holding other seats.", "HOLD_EXISTS", hold));
            case Acquisition.OrderPending(long orderId) -> conflict(new OrderPendingError(HttpStatus.CONFLICT.value(),
                    HttpStatus.CONFLICT.getReasonPhrase(),
                    "You already have a Pending Order. Pay for it or cancel it before holding other seats.",
                    "ORDER_PENDING", orderId));
            case Acquisition.SalesClosed() -> conflict(salesClosed());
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
    @Operation(summary = "Cancel a Hold made at the given revision and release its ShowSeats at once; a cancelled or expired Hold is returned unchanged")
    ResponseEntity<?> cancel(@PathVariable long holdId, @Valid @RequestBody CancelRequest request,
                             @AuthenticationPrincipal SignedInCustomer customer) {
        return switch (holds.cancel(customer.id(), holdId, request.revision())) {
            case Cancellation.Cancelled(HoldView hold) -> ResponseEntity.ok(hold);
            case Cancellation.Stale(HoldView hold) -> conflict(stale(hold));
            case Cancellation.NotFound() -> throw new NotFound();
        };
    }

    @PostMapping("/{holdId}/replace")
    @Operation(summary = "Replace the selection of an active Hold made at the given revision with one to six ShowSeats of any one Show, all or nothing, keeping its deadline")
    ResponseEntity<?> replace(@PathVariable long holdId, @Valid @RequestBody ReplaceRequest request,
                              @AuthenticationPrincipal SignedInCustomer customer) {
        Replacement replacement = holds.replace(customer.id(), holdId, request.revision(), request.showSeatIds());
        return switch (replacement) {
            case Replacement.Replaced(HoldView hold) -> ResponseEntity.ok(hold);
            case Replacement.SeatsUnavailable(List<SeatRef> seats) -> conflict(seatsUnavailable(seats));
            case Replacement.Stale(HoldView hold) -> conflict(stale(hold));
            case Replacement.NotActive(HoldView hold) -> conflict(holdConflict(switch (hold.status()) {
                case EXPIRED -> "Your Hold has expired. Hold seats again to continue.";
                case CHECKED_OUT -> "Your Hold has been checked out. Continue with your Order.";
                default -> "Your Hold was cancelled. Hold seats again to continue.";
            }, "HOLD_NOT_ACTIVE", hold));
            case Replacement.SalesClosed() -> conflict(salesClosed());
            case Replacement.Invalid(String message) -> ApiError.response(HttpStatus.BAD_REQUEST, message);
            case Replacement.NotFound() -> throw new NotFound();
        };
    }

    /**
     * Nothing changed because of the Customer's Hold, which is returned in its current state for
     * the browser to show: {@code HOLD_EXISTS} (cancel or replace it first), {@code STALE_HOLD}
     * (changed since the revision the request named) or {@code HOLD_NOT_ACTIVE} (cancelled, expired
     * or checked out).
     */
    record HoldConflictError(int status, String error, String message, String reason, HoldView hold) {
    }

    /**
     * Nothing was reserved because the Customer's one reservation is the Pending Order {@code orderId}
     * ({@code ORDER_PENDING}): pay for it or cancel it first.
     */
    record OrderPendingError(int status, String error, String message, String reason, long orderId) {
    }

    private static HoldConflictError holdConflict(String message, String reason, HoldView hold) {
        return new HoldConflictError(HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(), message,
                reason, hold);
    }

    private static HoldConflictError stale(HoldView hold) {
        return holdConflict("Your Hold was changed in another tab or device. Review it and try again.", "STALE_HOLD",
                hold);
    }

    private static SeatsUnavailableError seatsUnavailable(List<SeatRef> seats) {
        return new SeatsUnavailableError(HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(),
                "Some of these seats are no longer available: "
                        + seats.stream().map(SeatRef::label).collect(Collectors.joining(", ")) + ".",
                "SEATS_UNAVAILABLE", seats);
    }

    /** Nothing changed because the selection is for a Show that has started (the Sales Cutoff). */
    record SalesClosedError(int status, String error, String message, String reason) {
    }

    private static SalesClosedError salesClosed() {
        return new SalesClosedError(HttpStatus.CONFLICT.value(), HttpStatus.CONFLICT.getReasonPhrase(),
                "Sales for this Show have closed because it has started.", "SALES_CLOSED");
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

    /** {@code revision} is the Hold's revision the Customer decided to cancel. */
    record CancelRequest(@NotNull Integer revision) {
    }

    /** {@code revision} is the Hold's revision the selection was changed from. */
    record ReplaceRequest(@NotNull Integer revision, @NotNull List<@NotNull Long> showSeatIds) {
    }
}

package com.ticketbooking.order;

import com.ticketbooking.hold.HoldView;
import com.ticketbooking.hold.HoldView.HoldStatus;
import com.ticketbooking.identity.SignedInCustomer;
import com.ticketbooking.order.OrderView.OrderStatus;
import com.ticketbooking.order.Orders.Cancellation;
import com.ticketbooking.order.Orders.Checkout;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in Customer's Orders (ADR 0004). The Customer always comes from the session, and an
 * Order or Hold is looked up by its id and that Customer together, so another Customer's is Not Found.
 */
@RestController
@RequestMapping("/api/orders")
@SecurityRequirement(name = "bearer")
class OrderController {

    static final int MAX_PAGE_SIZE = 50;

    private final Orders orders;
    private final OrderHistory history;

    OrderController(Orders orders, OrderHistory history) {
        this.orders = orders;
        this.history = history;
    }

    @GetMapping
    @Operation(summary = "Order history: a page of the signed-in Customer's own Orders in every status, newest first, "
            + "each with its Event, Show and Venue, number of seats, total and when it was created, paid or cancelled")
    OrderHistoryPage history(@Parameter(description = "Only Orders in this status now; Expired from the deadline on")
                             @RequestParam(required = false) OrderStatus status,
                             @Parameter(description = "Page number, from 0")
                             @RequestParam(defaultValue = "0") @Min(0) int page,
                             @RequestParam(defaultValue = "10") @Min(1) @Max(MAX_PAGE_SIZE) int size,
                             @AuthenticationPrincipal SignedInCustomer customer) {
        return history.of(customer.id(), status, page, size);
    }

    @PostMapping
    @Operation(summary = "Check out an active Hold made at the given revision into a Pending Order with the same ShowSeats and deadline and locked prices")
    ResponseEntity<?> checkout(@Valid @RequestBody CheckoutRequest request,
                               @AuthenticationPrincipal SignedInCustomer customer) {
        return switch (orders.checkout(customer.id(), request.holdId(), request.revision())) {
            case Checkout.Created(OrderView order) ->
                    ResponseEntity.created(URI.create("/api/orders/" + order.id())).body(order);
            case Checkout.Retried(OrderView order) -> ResponseEntity.ok(order);
            case Checkout.HoldNotActive(HoldView hold) -> conflict(
                    hold.status() == HoldStatus.EXPIRED
                            ? "Your Hold has expired. Hold seats again to continue."
                            : "Your Hold was cancelled. Hold seats again to continue.",
                    "HOLD_NOT_ACTIVE", hold);
            case Checkout.Stale(HoldView hold) -> conflict(
                    "Your Hold was changed in another tab or device. Review it and try again.", "STALE_HOLD", hold);
            case Checkout.NotFound() -> throw new NotFound();
        };
    }

    /**
     * No Order was created because of the Customer's Hold, which is returned in its current state
     * for the browser to show: {@code HOLD_NOT_ACTIVE} (cancelled or expired) or {@code STALE_HOLD}
     * (changed since the revision the request named). The same shape as the Hold endpoints' conflicts.
     */
    record HoldConflictError(int status, String error, String message, String reason, HoldView hold) {
    }

    private static ResponseEntity<HoldConflictError> conflict(String message, String reason, HoldView hold) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new HoldConflictError(HttpStatus.CONFLICT.value(),
                HttpStatus.CONFLICT.getReasonPhrase(), message, reason, hold));
    }

    @GetMapping("/current")
    @Operation(summary = "The signed-in Customer's Pending Order before its deadline, or 204 No Content if there is none")
    ResponseEntity<OrderView> current(@AuthenticationPrincipal SignedInCustomer customer) {
        return orders.current(customer.id()).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "One of the signed-in Customer's Orders in its current state: pending, paid, expired or cancelled")
    OrderView order(@PathVariable long orderId, @AuthenticationPrincipal SignedInCustomer customer) {
        return orders.find(customer.id(), orderId).orElseThrow(NotFound::new);
    }

    @PostMapping("/{orderId}/cancel")
    @Operation(summary = "Cancel a Pending Order, releasing its ShowSeats at once and rejecting any open Payment Attempt; a cancelled or expired Order is returned unchanged and a Paid Order cannot be cancelled")
    ResponseEntity<?> cancel(@PathVariable long orderId, @AuthenticationPrincipal SignedInCustomer customer) {
        return switch (orders.cancel(customer.id(), orderId)) {
            case Cancellation.Cancelled(OrderView order) -> ResponseEntity.ok(order);
            case Cancellation.Paid(OrderView order) ->
                    conflict("This Order has already been paid, so it can no longer be cancelled.", "ORDER_PAID", order);
            case Cancellation.NotFound() -> throw new NotFound();
        };
    }

    /**
     * The Order was not changed, and is returned in its current state for the browser to show:
     * {@code ORDER_PAID} when cancelling an Order that is Paid, which is final.
     */
    record OrderConflictError(int status, String error, String message, String reason, OrderView order) {
    }

    private static ResponseEntity<OrderConflictError> conflict(String message, String reason, OrderView order) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new OrderConflictError(HttpStatus.CONFLICT.value(),
                HttpStatus.CONFLICT.getReasonPhrase(), message, reason, order));
    }

    /** {@code revision} is the Hold's revision the Customer decided to check out. */
    record CheckoutRequest(@NotNull Long holdId, @NotNull Integer revision) {
    }
}

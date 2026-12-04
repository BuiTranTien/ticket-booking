package com.ticketbooking.payment;

import com.ticketbooking.identity.SignedInAccount;
import com.ticketbooking.order.OrderView;
import com.ticketbooking.payment.Payments.Start;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in Customer's Payment Attempts (ADR 0005), whichever gateway they are paid through;
 * the mock gateway's own endpoint is {@link MockGatewayController}. An attempt or Order is looked up
 * by its id and the session's Customer together, so another Customer's is Not Found.
 */
@RestController
@SecurityRequirement(name = "bearer")
class PaymentController {

    private final Payments payments;

    PaymentController(Payments payments) {
        this.payments = payments;
    }

    @PostMapping("/api/orders/{orderId}/payment-attempts")
    @Operation(summary = "Start paying a Pending Order's full locked total; while an attempt is open, that attempt is returned")
    ResponseEntity<?> start(@PathVariable long orderId, @AuthenticationPrincipal SignedInAccount customer) {
        return switch (payments.start(customer.id(), orderId)) {
            case Start.Created(PaymentAttemptView attempt) ->
                    ResponseEntity.created(URI.create("/api/payment-attempts/" + attempt.id())).body(attempt);
            case Start.Existing(PaymentAttemptView attempt) -> ResponseEntity.ok(attempt);
            case Start.OrderNotPending(OrderView order) ->
                    conflict(endedMessage(order), "ORDER_NOT_PENDING", order);
            case Start.NotFound() -> throw new NotFound();
        };
    }

    @GetMapping("/api/payment-attempts/{attemptId}")
    @Operation(summary = "One of the signed-in Customer's Payment Attempts with its Order, and its Tickets once it has succeeded")
    PaymentAttemptView attempt(@PathVariable long attemptId, @AuthenticationPrincipal SignedInAccount customer) {
        return payments.find(customer.id(), attemptId).orElseThrow(NotFound::new);
    }

    /**
     * Nothing was paid because of the Order, which is returned in its current state for the
     * browser to show: {@code ORDER_NOT_PENDING} when it is paid, expired or cancelled.
     */
    record OrderConflictError(int status, String error, String message, String reason, OrderView order) {
    }

    private static ResponseEntity<OrderConflictError> conflict(String message, String reason, OrderView order) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new OrderConflictError(HttpStatus.CONFLICT.value(),
                HttpStatus.CONFLICT.getReasonPhrase(), message, reason, order));
    }

    /** Why an Order that has ended can no longer be paid. */
    static String endedMessage(OrderView order) {
        return switch (order.status()) {
            case PAID -> "This Order has already been paid.";
            case EXPIRED -> "This Order expired at its deadline, so it can no longer be paid.";
            case CANCELLED -> "This Order was cancelled, so it can no longer be paid.";
            case PENDING -> throw new IllegalArgumentException("A Pending Order has not ended");
        };
    }
}

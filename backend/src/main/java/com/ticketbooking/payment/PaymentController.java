package com.ticketbooking.payment;

import com.ticketbooking.identity.SignedInCustomer;
import com.ticketbooking.order.OrderView;
import com.ticketbooking.payment.Payments.Confirmation;
import com.ticketbooking.payment.Payments.Outcome;
import com.ticketbooking.payment.Payments.Start;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in Customer's Payment Attempts and the mock gateway (ADR 0005). An attempt or Order
 * is looked up by its id and the session's Customer together, so another Customer's is Not Found.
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
    ResponseEntity<?> start(@PathVariable long orderId, @AuthenticationPrincipal SignedInCustomer customer) {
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
    PaymentAttemptView attempt(@PathVariable long attemptId, @AuthenticationPrincipal SignedInCustomer customer) {
        return payments.find(customer.id(), attemptId).orElseThrow(NotFound::new);
    }

    @PostMapping("/api/payment-attempts/{attemptId}/confirm")
    @Operation(summary = "The mock gateway: confirm an attempt with success or failure; success pays the Order and issues one Ticket per ShowSeat")
    ResponseEntity<?> confirm(@PathVariable long attemptId, @Valid @RequestBody ConfirmRequest request,
                              @AuthenticationPrincipal SignedInCustomer customer) {
        return switch (payments.confirm(customer.id(), attemptId, request.outcome())) {
            case Confirmation.Settled(PaymentAttemptView attempt) -> ResponseEntity.ok(attempt);
            case Confirmation.Rejected(OrderView order, PaymentAttemptView attempt) ->
                    conflict(endedMessage(order), "PAYMENT_REJECTED", order, attempt);
            case Confirmation.Conflict(OrderView order, PaymentAttemptView attempt) ->
                    conflict(recordedMessage(attempt), "OUTCOME_CONFLICT", order, attempt);
            case Confirmation.NotFound() -> throw new NotFound();
        };
    }

    /**
     * The outcome did not pay the Order, which is returned with the attempt, both in their current
     * state, for the browser to show: {@code PAYMENT_REJECTED} when the Order had expired or been
     * cancelled when the outcome was processed, {@code OUTCOME_CONFLICT} when the attempt had
     * already been settled with the other outcome.
     */
    record PaymentConflictError(int status, String error, String message, String reason, OrderView order,
                                PaymentAttemptView attempt) {
    }

    /** {@code outcome} is what the Customer chose on the mock gateway screen. */
    record ConfirmRequest(@NotNull Outcome outcome) {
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

    private static ResponseEntity<PaymentConflictError> conflict(String message, String reason, OrderView order,
                                                                 PaymentAttemptView attempt) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new PaymentConflictError(HttpStatus.CONFLICT.value(),
                HttpStatus.CONFLICT.getReasonPhrase(), message, reason, order, attempt));
    }

    private static String recordedMessage(PaymentAttemptView attempt) {
        return switch (attempt.status()) {
            case SUCCEEDED -> "This payment has already been recorded as succeeded.";
            case FAILED -> "This payment has already been recorded as failed. Start a new payment to try again.";
            case OPEN, REJECTED -> throw new IllegalArgumentException("Not a recorded gateway outcome");
        };
    }

    private static String endedMessage(OrderView order) {
        return switch (order.status()) {
            case PAID -> "This Order has already been paid.";
            case EXPIRED -> "This Order expired at its deadline, so it can no longer be paid.";
            case CANCELLED -> "This Order was cancelled, so it can no longer be paid.";
            case PENDING -> throw new IllegalArgumentException("A Pending Order has not ended");
        };
    }
}

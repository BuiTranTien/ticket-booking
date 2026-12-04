package com.ticketbooking.payment;

import com.ticketbooking.identity.SignedInAccount;
import com.ticketbooking.order.OrderView;
import com.ticketbooking.payment.Payments.Confirmation;
import com.ticketbooking.payment.Payments.Outcome;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The mock gateway (ADR 0005, ADR 0010): the signed-in Customer chooses the outcome of their own
 * mock attempt in the browser. It exists only while the mock gateway is picked; no other gateway
 * accepts an outcome from the browser. An attempt is looked up by its id and the session's Customer
 * together, so another Customer's is Not Found, as is an attempt started on another gateway.
 */
@RestController
@SecurityRequirement(name = "bearer")
@Conditional(PaymentGatewayConfiguration.MockGatewayChosen.class)
class MockGatewayController {

    private final Payments payments;

    MockGatewayController(Payments payments) {
        this.payments = payments;
    }

    @PostMapping("/api/payment-attempts/{attemptId}/confirm")
    @Operation(summary = "The mock gateway: confirm an attempt with success or failure; success pays the Order and issues one Ticket per ShowSeat")
    ResponseEntity<?> confirm(@PathVariable long attemptId, @Valid @RequestBody ConfirmRequest request,
                              @AuthenticationPrincipal SignedInAccount customer) {
        if (!payments.isOwnAttempt(customer.id(), attemptId, PaymentGateway.Kind.MOCK)) {
            throw new NotFound();
        }
        return switch (payments.settle(attemptId, PaymentGateway.Kind.MOCK, request.outcome())) {
            case Confirmation.Settled(PaymentAttemptView attempt) -> ResponseEntity.ok(attempt);
            case Confirmation.Rejected(OrderView order, PaymentAttemptView attempt) ->
                    conflict(PaymentController.endedMessage(order), "PAYMENT_REJECTED", order, attempt);
            case Confirmation.Conflict(OrderView order, PaymentAttemptView attempt) ->
                    conflict(recordedMessage(attempt), "OUTCOME_CONFLICT", order, attempt);
            case Confirmation.NotFound() -> throw new NotFound();
        };
    }

    /** {@code outcome} is what the Customer chose on the mock gateway screen. */
    record ConfirmRequest(@NotNull Outcome outcome) {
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
}

package com.ticketbooking.shared.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Turns deliberate refusals such as {@link NotFound} into their {@link ApiError} responses. */
@RestControllerAdvice
class ApiErrorHandler {

    @ExceptionHandler(NotFound.class)
    ResponseEntity<ApiError> notFound() {
        return ApiError.response(HttpStatus.NOT_FOUND, "Not found.");
    }

    @ExceptionHandler(BadRequest.class)
    ResponseEntity<ApiError> badRequest(BadRequest refusal) {
        return ApiError.response(HttpStatus.BAD_REQUEST, refusal.getMessage());
    }

    /** A query or path parameter of the wrong type, such as an unknown Genre or a malformed date. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> typeMismatch(MethodArgumentTypeMismatchException mismatch) {
        return ApiError.response(HttpStatus.BAD_REQUEST, "Invalid value for '" + mismatch.getName() + "'.");
    }

    /** A parameter outside its constraints, such as a page size above the maximum. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiError> invalidParameter(HandlerMethodValidationException invalid) {
        String names = String.join(", ", invalid.getParameterValidationResults().stream()
                .map(result -> "'" + result.getMethodParameter().getParameterName() + "'").distinct().toList());
        return ApiError.response(HttpStatus.BAD_REQUEST, "Invalid value for " + names + ".");
    }
}

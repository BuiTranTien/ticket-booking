package com.ticketbooking.shared.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns deliberate refusals such as {@link NotFound} into their {@link ApiError} responses. */
@RestControllerAdvice
class ApiErrorHandler {

    @ExceptionHandler(NotFound.class)
    ResponseEntity<ApiError> notFound() {
        return ApiError.response(HttpStatus.NOT_FOUND, "Not found.");
    }
}

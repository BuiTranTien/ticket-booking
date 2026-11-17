package com.ticketbooking.shared.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The body of an error the API answers deliberately. It never echoes the request (no path, id or
 * timestamp), so two requests refused for the same reason get identical responses.
 */
public record ApiError(int status, String error, String message) {

    public static ApiError of(HttpStatus status, String message) {
        return new ApiError(status.value(), status.getReasonPhrase(), message);
    }

    public static ResponseEntity<ApiError> response(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(of(status, message));
    }
}

package com.ticketbooking.shared.web;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The body of a request refused for invalid fields: like {@link ApiError}, plus what is wrong with
 * each field, by field name, for a form to show beside its inputs.
 */
public record InvalidFields(int status, String error, String message, Map<String, List<String>> fieldErrors) {

    public static ResponseEntity<InvalidFields> response(Map<String, List<String>> fieldErrors) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status)
                .body(new InvalidFields(status.value(), status.getReasonPhrase(), "Some fields are invalid.", fieldErrors));
    }
}

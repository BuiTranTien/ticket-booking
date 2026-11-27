package com.ticketbooking.shared.web;

import java.util.List;
import java.util.Map;

/**
 * A request body whose fields are well-formed but refused by a rule that needs the current state,
 * such as a start time in the past; answered as {@link InvalidFields}, like a failed validation.
 */
public final class RejectedFields extends RuntimeException {

    private final Map<String, List<String>> fieldErrors;

    public RejectedFields(String field, String error) {
        super("Some fields are invalid.", null, false, false);
        this.fieldErrors = Map.of(field, List.of(error));
    }

    public Map<String, List<String>> fieldErrors() {
        return fieldErrors;
    }
}

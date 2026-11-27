package com.ticketbooking.shared.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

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

    @ExceptionHandler(RejectedFields.class)
    ResponseEntity<InvalidFields> rejectedFields(RejectedFields refusal) {
        return InvalidFields.response(refusal.fieldErrors());
    }

    @ExceptionHandler(Conflict.class)
    ResponseEntity<ApiError> conflict(Conflict refusal) {
        return ApiError.response(HttpStatus.CONFLICT, refusal.getMessage());
    }

    /** An uploaded file over the multipart limit, which is the largest Event image allowed (ADR 0009). */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiError> tooLarge() {
        return ApiError.response(HttpStatus.BAD_REQUEST, "The image is larger than 5 MB.");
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

    /** A request body outside its constraints: every invalid field, with what is wrong with it. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<InvalidFields> invalidBody(MethodArgumentNotValidException invalid) {
        Map<String, List<String>> fieldErrors = new TreeMap<>();
        invalid.getBindingResult().getFieldErrors().forEach(error ->
                fieldErrors.computeIfAbsent(error.getField(), field -> new ArrayList<>()).add(error.getDefaultMessage()));
        fieldErrors.values().forEach(messages -> messages.sort(null));
        return InvalidFields.response(fieldErrors);
    }
}

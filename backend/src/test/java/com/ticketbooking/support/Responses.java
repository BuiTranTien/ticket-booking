package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Assertions about whole API responses, as a client that compared two of them would see them. */
public final class Responses {

    /**
     * Headers that may differ between two otherwise identical responses: the time, and the
     * hop-by-hop connection headers, which describe the HTTP connection rather than the resource
     * (Tomcat closes a keep-alive connection after a number of requests, whichever they are).
     */
    private static final Set<String> VARYING_HEADERS = Set.of("date", "connection", "keep-alive");

    private Responses() {
    }

    /**
     * {@code actual} has the same status, body and headers as {@code expected}, apart from the
     * headers that vary between identical responses (the time and the connection headers).
     */
    public static void assertIndistinguishable(ApiResponse actual, ApiResponse expected, String description) {
        assertThat(actual.status()).as(description + " status").isEqualTo(expected.status());
        assertThat(actual.body()).as(description + " body").isEqualTo(expected.body());
        assertThat(comparableHeaders(actual)).as(description + " headers").isEqualTo(comparableHeaders(expected));
    }

    /** The names of the fields a 400 response for invalid fields says are wrong. */
    public static List<String> fieldsWithErrors(ApiResponse response) {
        assertThat(response.body().has("fieldErrors")).as("a response for invalid fields").isTrue();
        return List.copyOf(response.body().get("fieldErrors").propertyNames());
    }

    private static Map<String, List<String>> comparableHeaders(ApiResponse response) {
        Map<String, List<String>> headers = new TreeMap<>();
        response.headers().map().forEach((name, values) -> {
            if (!VARYING_HEADERS.contains(name.toLowerCase())) {
                headers.put(name.toLowerCase(), values);
            }
        });
        return headers;
    }
}

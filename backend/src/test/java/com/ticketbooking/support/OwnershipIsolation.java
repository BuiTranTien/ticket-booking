package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Case A-02 for any Customer-owned resource (Hold, Order, Payment Attempt, Ticket): a request for
 * another Customer's resource and one for a nonexistent resource get the identical Not Found, so
 * nobody can probe who owns what (ADR 0002). Use it in every feature that serves an owned
 * resource, for reads and changes alike:
 *
 * <pre>{@code
 * ApiResponse own = OwnershipIsolation.assertHiddenFromOthers(
 *         (as, id) -> as.post("/api/holds/" + id + "/cancel", Map.of("revision", 1)), owner, other, holdId, unknownHoldId);
 * }</pre>
 *
 * Then assert, through the API and SQL, that the other Customer's request changed nothing.
 */
public final class OwnershipIsolation {

    /**
     * Headers that may differ between two otherwise identical responses: the time, and the
     * hop-by-hop connection headers, which describe the HTTP connection rather than the resource
     * (Tomcat closes a keep-alive connection after a number of requests, whichever they are).
     */
    private static final Set<String> VARYING_HEADERS = Set.of("date", "connection", "keep-alive");

    private OwnershipIsolation() {
    }

    /** One request for the owned resource {@code id}, made in the session {@code as}. */
    @FunctionalInterface
    public interface OwnedRequest {
        ApiResponse send(BrowserSession as, long id);
    }

    /**
     * Sends {@code request} as {@code other} for {@code ownedId}, as {@code other} for
     * {@code nonexistentId} and as {@code owner} for {@code nonexistentId}, and asserts all three
     * are the same 404 with the same headers and body. Finally sends it as {@code owner} for
     * {@code ownedId}, asserts that succeeds, and returns that response.
     */
    public static ApiResponse assertHiddenFromOthers(OwnedRequest request, BrowserSession owner, BrowserSession other,
                                                     long ownedId, long nonexistentId) {
        ApiResponse othersResource = request.send(other, ownedId);
        ApiResponse nonexistent = request.send(other, nonexistentId);
        ApiResponse ownersNonexistent = request.send(owner, nonexistentId);

        assertThat(othersResource.status()).as("another Customer's resource").isEqualTo(404);
        assertThat(nonexistent.status()).as("a nonexistent resource").isEqualTo(404);
        assertIdentical(othersResource, nonexistent);
        assertIdentical(ownersNonexistent, nonexistent);

        ApiResponse own = request.send(owner, ownedId);
        assertThat(own.status()).as("the owner reaches the resource").isBetween(200, 299);
        return own;
    }

    private static void assertIdentical(ApiResponse actual, ApiResponse expected) {
        assertThat(actual.status()).isEqualTo(expected.status());
        assertThat(actual.body()).as("Not Found body").isEqualTo(expected.body());
        assertThat(comparableHeaders(actual)).as("Not Found headers").isEqualTo(comparableHeaders(expected));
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

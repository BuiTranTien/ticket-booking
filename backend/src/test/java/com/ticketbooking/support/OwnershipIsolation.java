package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;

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
        Responses.assertIndistinguishable(othersResource, nonexistent, "Not Found");
        Responses.assertIndistinguishable(ownersNonexistent, nonexistent, "Not Found");

        ApiResponse own = request.send(owner, ownedId);
        assertThat(own.status()).as("the owner reaches the resource").isBetween(200, 299);
        return own;
    }
}

package com.ticketbooking.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Drives the running application over real HTTP, exactly as the browser app does. Thread-safe,
 * so race cases can share one instance across threads.
 */
public final class ApiClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Environment environment;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    ApiClient(Environment environment) {
        this.environment = environment;
    }

    public ApiResponse get(String path) {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri(path)).GET().header("Accept", "application/json"));
        String body = response.body();
        return new ApiResponse(response.statusCode(), body.isBlank() ? null : JSON.readTree(body));
    }

    /** A GET for a non-JSON resource, such as a documentation page. */
    public TextResponse getText(String path) {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri(path)).GET());
        return new TextResponse(response.statusCode(), response.uri().getPath(), response.body());
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return http.send(request.timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling the API", e);
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + environment.getRequiredProperty("local.server.port") + path);
    }

    /** An HTTP status and the parsed JSON body, or {@code null} for an empty body. */
    public record ApiResponse(int status, JsonNode body) {
    }

    /** {@code path} is where the response came from after following redirects. */
    public record TextResponse(int status, String path, String body) {
    }
}

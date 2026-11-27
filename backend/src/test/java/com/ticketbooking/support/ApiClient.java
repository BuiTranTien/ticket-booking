package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Drives the running application over real HTTP, exactly as the browser app does. Thread-safe,
 * so race cases can share one instance across threads. Requests are anonymous unless they go
 * through a {@link BrowserSession} from {@link #signIn}.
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
        return send("GET", path, null, Map.of());
    }

    public ApiResponse post(String path, Object body) {
        return send("POST", path, body, Map.of());
    }

    /**
     * Any JSON request. {@code body} is serialised as JSON unless {@code null}; {@code headers}
     * are added as given (for example {@code Authorization} or {@code Cookie}).
     */
    public ApiResponse send(String method, String path, Object body, Map<String, String> headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).header("Accept", "application/json");
        headers.forEach(request::header);
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        HttpResponse<String> response = send(request);
        String text = response.body();
        return new ApiResponse(response.statusCode(), text.isBlank() ? null : JSON.readTree(text), response.headers());
    }

    /**
     * A {@code multipart/form-data} POST with one file, as a browser form upload sends it;
     * {@code headers} are added as given.
     */
    public ApiResponse upload(String path, String field, String filename, String contentType, byte[] file,
                              Map<String, String> headers) {
        String boundary = "----test-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + field + "\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(file);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Accept", "application/json")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        headers.forEach(request::header);
        HttpResponse<String> response = send(request);
        String text = response.body();
        return new ApiResponse(response.statusCode(), text.isBlank() ? null : JSON.readTree(text), response.headers());
    }

    /** A GET for a binary resource, such as a stored image. */
    public BinaryResponse getBytes(String path) {
        try {
            HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(uri(path)).GET()
                    .timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofByteArray());
            return new BinaryResponse(response.statusCode(), response.headers().firstValue("Content-Type").orElse(null),
                    response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling the API", e);
        }
    }

    /** Signs in through the API and returns the new session; fails the test if sign-in is refused. */
    public BrowserSession signIn(String email, String password) {
        ApiResponse response = post("/api/auth/sign-in", Map.of("email", email, "password", password));
        assertThat(response.status()).as("sign-in of " + email).isEqualTo(200);
        return new BrowserSession(this, response);
    }

    /** Registers a Customer through the API and returns the Session it starts; fails the test if refused. */
    public BrowserSession register(String email, String password, String fullName) {
        ApiResponse response = post("/api/auth/register",
                Map.of("email", email, "password", password, "fullName", fullName));
        assertThat(response.status()).as("registration of " + email).isEqualTo(201);
        return new BrowserSession(this, response);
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

    /** An HTTP status, the parsed JSON body (or {@code null} for an empty body) and the headers. */
    public record ApiResponse(int status, JsonNode body, HttpHeaders headers) {

        /** The cookie of that name this response sets, including one it clears. */
        public Optional<HttpCookie> setCookie(String name) {
            return headers.allValues("Set-Cookie").stream()
                    .flatMap(header -> HttpCookie.parse(header).stream())
                    .filter(cookie -> cookie.getName().equals(name))
                    .findFirst();
        }
    }

    public record BinaryResponse(int status, String contentType, byte[] body) {
    }

    /** {@code path} is where the response came from after following redirects. */
    public record TextResponse(int status, String path, String body) {
    }
}

package com.ticketbooking.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The inbox of the real SMTP server the application sends to in tests: Mailpit in Testcontainers,
 * read through its HTTP API. {@link FreshDatabase#reset} empties it along with the database.
 */
public final class Mailbox {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String apiUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    Mailbox(String apiUrl) {
        this.apiUrl = apiUrl;
    }

    /** Every message received, oldest first, with its full text. */
    public List<Message> messages() {
        JsonNode summaries = get("/api/v1/messages?limit=1000").get("messages");
        return summaries.valueStream().toList().reversed().stream()
                .map(summary -> {
                    JsonNode message = get("/api/v1/message/" + summary.get("ID").asString());
                    return new Message(
                            message.get("From").get("Address").asString(),
                            message.get("To").valueStream().map(to -> to.get("Address").asString()).toList(),
                            message.get("Subject").asString(),
                            message.get("Text").asString());
                })
                .toList();
    }

    /**
     * Waits until at least {@code count} messages have arrived, for mail sent in the background,
     * and returns them all; fails after {@code timeout}.
     */
    public List<Message> awaitMessages(int count, Duration timeout) {
        Instant giveUp = Instant.now().plus(timeout);
        while (true) {
            List<Message> messages = messages();
            if (messages.size() >= count) {
                return messages;
            }
            if (Instant.now().isAfter(giveUp)) {
                throw new AssertionError("Expected " + count + " message(s) within " + timeout + " but got "
                        + messages.size());
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for mail", e);
            }
        }
    }

    /** Deletes every message. */
    public void clear() {
        send(HttpRequest.newBuilder(URI.create(apiUrl + "/api/v1/messages")).DELETE());
    }

    private JsonNode get(String path) {
        return JSON.readTree(send(HttpRequest.newBuilder(URI.create(apiUrl + path)).GET()));
    }

    private String send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = http.send(request.timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Mailpit answered " + response.statusCode() + ": " + response.body());
            }
            return response.body();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading the mailbox", e);
        }
    }

    /** One received email: its sender, recipients, subject and plain-text body. */
    public record Message(String from, List<String> to, String subject, String text) {
    }
}

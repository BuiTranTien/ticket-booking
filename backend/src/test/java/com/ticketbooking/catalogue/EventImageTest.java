package com.ticketbooking.catalogue;

import static com.ticketbooking.support.SeedAccounts.ORGANIZER_1;
import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.ApiClient.BinaryResponse;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.TestCustomers;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Event images (ADR 0009): an Organizer uploads a JPEG, PNG or WebP of at most 5 MB through the
 * backend into the image store, here the local one, needing no Cloudinary account.
 */
@IntegrationTest
class EventImageTest {

    private static final int FIVE_MB = 5 * 1024 * 1024;

    /** The first bytes of each accepted type; the store reads the type from them, not from the name. */
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R'};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F'};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @Autowired
    ApiClient api;

    @Autowired
    TestCustomers accounts;

    @Autowired
    JdbcClient jdbc;

    BrowserSession organizer;
    long event;

    @BeforeEach
    void signIn() {
        organizer = accounts.signIn(ORGANIZER_1);
        event = jdbc.sql("select id from event where name = ?").param(EVENT_1).query(Long.class).single();
    }

    @Test
    void an_uploaded_image_becomes_the_events_image_and_is_served_back() {
        byte[] png = padded(PNG, 2048);

        ApiResponse uploaded = upload("poster.png", "image/png", png);

        assertThat(uploaded.status()).isEqualTo(200);
        String url = uploaded.body().get("imageUrl").asString();
        assertThat(url).startsWith("/images/").endsWith(".png");
        BinaryResponse served = api.getBytes(url);
        assertThat(served.status()).isEqualTo(200);
        assertThat(served.contentType()).isEqualTo("image/png");
        assertThat(served.body()).isEqualTo(png);
        assertThat(api.get("/api/events?size=50").body().get("items").valueStream()
                .filter(e -> e.get("name").asString().equals(EVENT_1)).findFirst().orElseThrow()
                .get("imageUrl").asString()).as("the catalogue shows it").isEqualTo(url);
    }

    @Test
    void jpeg_and_webp_are_accepted_whatever_the_file_is_called() {
        ApiResponse jpeg = upload("photo", "application/octet-stream", padded(JPEG, 100));
        ApiResponse webp = upload("photo.webp", "image/webp", padded(WEBP, 100));

        assertThat(jpeg.status()).isEqualTo(200);
        assertThat(jpeg.body().get("imageUrl").asString()).endsWith(".jpg");
        assertThat(webp.status()).isEqualTo(200);
        assertThat(webp.body().get("imageUrl").asString()).endsWith(".webp");
    }

    @Test
    void other_file_types_are_rejected_whatever_they_claim_to_be() {
        String before = imageUrl();
        long entriesBefore = auditEntries();

        ApiResponse gif = upload("anim.png", "image/png", padded("GIF89a".getBytes(), 100));
        ApiResponse svg = upload("logo.svg", "image/svg+xml", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes());
        ApiResponse empty = upload("empty.png", "image/png", new byte[0]);

        for (ApiResponse refused : new ApiResponse[] {gif, svg}) {
            assertThat(refused.status()).isEqualTo(400);
            assertThat(refused.body().get("message").asString()).isEqualTo("The image must be a JPEG, PNG or WebP file.");
        }
        assertThat(empty.status()).isEqualTo(400);
        assertThat(imageUrl()).isEqualTo(before);
        assertThat(auditEntries()).as("a refused upload is no change").isEqualTo(entriesBefore);
    }

    @Test
    void images_over_five_megabytes_are_rejected() {
        String before = imageUrl();

        ApiResponse tooLarge = upload("huge.png", "image/png", padded(PNG, FIVE_MB + 1));
        ApiResponse largest = upload("large.png", "image/png", padded(PNG, FIVE_MB));

        assertThat(tooLarge.status()).isEqualTo(400);
        assertThat(tooLarge.body().get("message").asString()).isEqualTo("The image is larger than 5 MB.");
        assertThat(largest.status()).as("exactly 5 MB").isEqualTo(200);
        assertThat(imageUrl()).isNotEqualTo(before).isEqualTo(largest.body().get("imageUrl").asString());
    }

    private ApiResponse upload(String filename, String contentType, byte[] file) {
        return organizer.upload("/api/organizer/events/" + event + "/image", "image", filename, contentType, file);
    }

    private String imageUrl() {
        return jdbc.sql("select image_url from event where id = ?").param(event).query(String.class).single();
    }

    private long auditEntries() {
        return jdbc.sql("select count(*) from audit_entry where action = 'EVENT_IMAGE_CHANGED'").query(Long.class).single();
    }

    private static byte[] padded(byte[] start, int length) {
        byte[] file = Arrays.copyOf(start, length);
        for (int i = start.length; i < length; i++) {
            file[i] = (byte) i;
        }
        return file;
    }
}

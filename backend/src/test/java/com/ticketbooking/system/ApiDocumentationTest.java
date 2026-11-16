package com.ticketbooking.system;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient;
import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class ApiDocumentationTest {

    @Autowired
    ApiClient api;

    @Test
    void the_running_application_serves_its_openapi_document() {
        ApiResponse response = api.get("/api/docs");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("openapi").asString()).startsWith("3.");
        assertThat(response.body().get("paths").has("/api/system/status")).isTrue();
    }

    @Test
    void the_running_application_serves_the_swagger_ui() {
        ApiClient.TextResponse page = api.getText("/api/docs/ui");

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.path()).as("stays under /api so the browser app's proxy reaches it").startsWith("/api/");
        assertThat(page.body()).contains("swagger-ui");
    }
}

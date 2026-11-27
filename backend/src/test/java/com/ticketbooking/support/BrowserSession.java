package com.ticketbooking.support;

import com.ticketbooking.support.ApiClient.ApiResponse;
import java.net.HttpCookie;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One signed-in browser session as the browser app holds it: an access token sent as a Bearer
 * token, and the refresh token in its HttpOnly cookie. Requests carry both, as a browser would.
 * {@link #refresh} replaces the access token when the server issues a new one.
 */
public final class BrowserSession {

    public static final String REFRESH_COOKIE = "refresh_token";

    private final ApiClient api;
    private final String refreshToken;
    private volatile String accessToken;

    BrowserSession(ApiClient api, ApiResponse signIn) {
        this.api = api;
        this.accessToken = signIn.body().get("accessToken").asString();
        this.refreshToken = signIn.setCookie(REFRESH_COOKIE).map(HttpCookie::getValue)
                .orElseThrow(() -> new AssertionError("sign-in set no refresh token cookie"));
    }

    public String accessToken() {
        return accessToken;
    }

    public String refreshToken() {
        return refreshToken;
    }

    public ApiResponse get(String path) {
        return send("GET", path, null);
    }

    public ApiResponse post(String path, Object body) {
        return send("POST", path, body);
    }

    public ApiResponse send(String method, String path, Object body) {
        return api.send(method, path, body, headers(true));
    }

    /** Uploads one file as a {@code multipart/form-data} form field, as a browser form does. */
    public ApiResponse upload(String path, String field, String filename, String contentType, byte[] file) {
        return api.upload(path, field, filename, contentType, file, headers(true));
    }

    /** Asks for a new access token with the refresh token cookie, keeping it when one is issued. */
    public ApiResponse refresh() {
        ApiResponse response = api.send("POST", "/api/auth/refresh", null, headers(false));
        if (response.status() == 200) {
            accessToken = response.body().get("accessToken").asString();
        }
        return response;
    }

    /** Signs out as the browser app does: with the refresh token cookie only. */
    public ApiResponse logout() {
        return api.send("POST", "/api/auth/logout", null, headers(false));
    }

    private Map<String, String> headers(boolean withAccessToken) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Cookie", REFRESH_COOKIE + "=" + refreshToken);
        if (withAccessToken) {
            headers.put("Authorization", "Bearer " + accessToken);
        }
        return headers;
    }
}

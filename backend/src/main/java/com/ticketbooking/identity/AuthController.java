package com.ticketbooking.identity;

import com.ticketbooking.identity.CustomerSessions.Issued;
import com.ticketbooking.shared.web.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-in, refresh and logout (ADR 0002). The access token goes in the response body for the
 * browser app to keep in memory; the refresh token goes in an HttpOnly cookie scoped to these
 * endpoints, so a page reload can resume the session while scripts never see the refresh token.
 */
@RestController
@RequestMapping("/api")
class AuthController {

    static final String REFRESH_COOKIE = "refresh_token";
    private static final String REFRESH_COOKIE_PATH = "/api/auth";

    private final CustomerSessions sessions;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final boolean secureCookie;

    AuthController(CustomerSessions sessions, JdbcClient jdbc, Clock clock,
                   @Value("${ticket-booking.auth.secure-cookie:false}") boolean secureCookie) {
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.clock = clock;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/auth/sign-in")
    @Operation(summary = "Sign in with email and password: starts a seven-day session and returns a 15-minute access token")
    ResponseEntity<?> signIn(@Valid @RequestBody SignInRequest request) {
        return sessions.signIn(request.email(), request.password())
                .<ResponseEntity<?>>map(this::signedIn)
                .orElseGet(() -> ApiError.response(HttpStatus.UNAUTHORIZED, "The email or password is incorrect."));
    }

    @PostMapping("/auth/refresh")
    @Operation(summary = "A new access token for the session in the refresh token cookie; never extends the session")
    ResponseEntity<?> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        Optional<Issued> issued = present(refreshToken) ? sessions.refresh(refreshToken) : Optional.empty();
        return issued.<ResponseEntity<?>>map(this::signedIn)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.SET_COOKIE, clearedRefreshCookie().toString())
                        .body(ApiError.of(HttpStatus.UNAUTHORIZED, "The session has ended. Please sign in again.")));
    }

    @PostMapping("/auth/logout")
    @Operation(summary = "End this browser's session at once: its refresh token and access tokens stop working")
    ResponseEntity<Void> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        if (present(refreshToken)) {
            sessions.revoke(refreshToken);
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, clearedRefreshCookie().toString()).build();
    }

    @GetMapping("/me")
    @Operation(summary = "The signed-in Customer", security = @SecurityRequirement(name = "bearer"))
    CustomerView me(@AuthenticationPrincipal SignedInCustomer customer) {
        return new CustomerView(jdbc.sql("select email from customer where id = ?")
                .param(customer.id()).query(String.class).single());
    }

    private static boolean present(String refreshToken) {
        return refreshToken != null && !refreshToken.isEmpty();
    }

    private ResponseEntity<SessionView> signedIn(Issued issued) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(issued.refreshToken(), issued.sessionExpiresAt()).toString())
                .body(new SessionView(issued.accessToken(), issued.accessTokenExpiresAt(), issued.sessionExpiresAt(),
                        new CustomerView(issued.email())));
    }

    /** The cookie expires with the session, so the browser drops it when it can no longer refresh. */
    private ResponseCookie refreshCookie(String value, Instant sessionExpiresAt) {
        return refreshCookieBuilder(value).maxAge(Duration.between(clock.instant(), sessionExpiresAt)).build();
    }

    private ResponseCookie clearedRefreshCookie() {
        return refreshCookieBuilder("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder refreshCookieBuilder(String value) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(secureCookie)
                .sameSite("Strict")
                .path(REFRESH_COOKIE_PATH);
    }

    record SignInRequest(@NotBlank String email, @NotBlank String password) {
    }

    /** Send {@code accessToken} as {@code Authorization: Bearer} until {@code accessTokenExpiresAt}. */
    record SessionView(String accessToken, Instant accessTokenExpiresAt, Instant sessionExpiresAt,
                       CustomerView customer) {
    }

    record CustomerView(String email) {
    }
}

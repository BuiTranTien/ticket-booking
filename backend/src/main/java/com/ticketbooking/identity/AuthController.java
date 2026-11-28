package com.ticketbooking.identity;

import com.ticketbooking.identity.AccountSessions.Issued;
import com.ticketbooking.identity.AccountSessions.SignIn;
import com.ticketbooking.shared.web.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Registration, sign-in, refresh and logout (ADR 0002, ADR 0006). The access token goes in the
 * response body for the browser app to keep in memory; the refresh token goes in an HttpOnly
 * cookie scoped to these endpoints, so a page reload can resume the session while scripts never
 * see the refresh token. Registering signs the new Customer in exactly as signing in does.
 */
@RestController
@RequestMapping("/api")
class AuthController {

    static final String REFRESH_COOKIE = "refresh_token";
    private static final String REFRESH_COOKIE_PATH = "/api/auth";

    private final AccountSessions sessions;
    private final Accounts accounts;
    private final Clock clock;
    private final boolean secureCookie;

    AuthController(AccountSessions sessions, Accounts accounts, Clock clock,
                   @Value("${ticket-booking.auth.secure-cookie:false}") boolean secureCookie) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.clock = clock;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/auth/register")
    @Operation(summary = "Register a Customer and sign them in: starts a session exactly as sign-in does")
    ResponseEntity<?> register(@Valid @RequestBody RegistrationRequest request) {
        return accounts.register(request.email(), request.password(), request.fullName())
                .<ResponseEntity<?>>map(issued -> signedIn(HttpStatus.CREATED, issued))
                .orElseGet(() -> ApiError.response(HttpStatus.CONFLICT, "An account with this email already exists."));
    }

    @PostMapping("/auth/sign-in")
    @Operation(summary = "Sign in with email and password: starts a seven-day session and returns a 15-minute access token; "
            + "403 for a locked Account")
    ResponseEntity<?> signIn(@Valid @RequestBody SignInRequest request) {
        return switch (sessions.signIn(request.email(), request.password())) {
            case SignIn.SignedIn(Issued issued) -> signedIn(HttpStatus.OK, issued);
            case SignIn.Refused() -> ApiError.response(HttpStatus.UNAUTHORIZED, "The email or password is incorrect.");
            case SignIn.Locked() -> ApiError.response(HttpStatus.FORBIDDEN, "This account is locked.");
        };
    }

    @PostMapping("/auth/refresh")
    @Operation(summary = "A new access token for the session in the refresh token cookie; never extends the session")
    ResponseEntity<?> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        Optional<Issued> issued = present(refreshToken) ? sessions.refresh(refreshToken) : Optional.empty();
        return issued.<ResponseEntity<?>>map(session -> signedIn(HttpStatus.OK, session))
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

    private static boolean present(String refreshToken) {
        return refreshToken != null && !refreshToken.isEmpty();
    }

    private ResponseEntity<SessionView> signedIn(HttpStatus status, Issued issued) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, refreshCookie(issued.refreshToken(), issued.sessionExpiresAt()).toString())
                .body(new SessionView(issued.accessToken(), issued.accessTokenExpiresAt(), issued.sessionExpiresAt(),
                        issued.account()));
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

    /** Surrounding spaces are not part of an email or name. */
    record RegistrationRequest(@NotBlank @Email @Size(max = 254) String email,
                               @AccountPassword String password,
                               @NotBlank @Size(max = 100) String fullName) {

        RegistrationRequest {
            email = email == null ? null : email.strip();
            fullName = fullName == null ? null : fullName.strip();
        }
    }

    /** Send {@code accessToken} as {@code Authorization: Bearer} until {@code accessTokenExpiresAt}. */
    record SessionView(String accessToken, Instant accessTokenExpiresAt, Instant sessionExpiresAt,
                       AccountView account) {
    }
}

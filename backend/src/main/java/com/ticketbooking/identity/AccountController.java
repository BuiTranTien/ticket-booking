package com.ticketbooking.identity;

import com.ticketbooking.shared.web.InvalidFields;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in Account's own details and password. Outside {@code /api/auth}, so the access token
 * says which Account and Session is asking.
 */
@RestController
@RequestMapping("/api/me")
@SecurityRequirement(name = "bearer")
class AccountController {

    private final Accounts accounts;
    private final JdbcClient jdbc;

    AccountController(Accounts accounts, JdbcClient jdbc) {
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    @GetMapping
    @Operation(summary = "The signed-in Account")
    AccountView me(@AuthenticationPrincipal SignedInCustomer account) {
        return AccountView.of(jdbc, account.id());
    }

    @PostMapping("/password")
    @Operation(summary = "Change the password, giving the current one: ends every other session of this Account at once")
    ResponseEntity<?> changePassword(@AuthenticationPrincipal SignedInCustomer account,
                                     @Valid @RequestBody PasswordChange request) {
        if (!accounts.changePassword(account.id(), account.sessionId(), request.currentPassword(), request.newPassword())) {
            return InvalidFields.response(Map.of("currentPassword", List.of("is incorrect")));
        }
        return ResponseEntity.noContent().build();
    }

    record PasswordChange(@NotNull String currentPassword, @AccountPassword String newPassword) {
    }
}

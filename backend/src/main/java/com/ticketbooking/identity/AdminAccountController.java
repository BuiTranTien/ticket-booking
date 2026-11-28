package com.ticketbooking.identity;

import com.ticketbooking.shared.web.ApiError;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Account management (ADR 0006), open only to Admins: listing Accounts, creating Organizers, and
 * locking and unlocking any Account but an Admin.
 * Roles never change, so there is no endpoint to change one.
 */
@RestController
@RequestMapping("/api/admin")
@SecurityRequirement(name = "bearer")
class AdminAccountController {

    private final Accounts accounts;
    private final AccountLocks locks;
    private final JdbcClient jdbc;

    AdminAccountController(Accounts accounts, AccountLocks locks, JdbcClient jdbc) {
        this.accounts = accounts;
        this.locks = locks;
        this.jdbc = jdbc;
    }

    @GetMapping("/accounts")
    @Operation(summary = "Every Account in creation order, with its Role and whether it is locked")
    List<ManagedAccountView> accounts() {
        return ManagedAccountView.all(jdbc);
    }

    @PostMapping("/organizers")
    @Operation(summary = "Create an Organizer with a temporary password, which it can then change")
    ResponseEntity<?> createOrganizer(@AuthenticationPrincipal SignedInAccount admin,
                                      @Valid @RequestBody OrganizerRequest request) {
        return accounts.createOrganizer(admin.id(), request.email(), request.temporaryPassword(), request.fullName())
                .<ResponseEntity<?>>map(id -> ResponseEntity.created(URI.create("/api/admin/accounts/" + id))
                        .body(ManagedAccountView.find(jdbc, id).orElseThrow(NotFound::new)))
                .orElseGet(() -> ApiError.response(HttpStatus.CONFLICT, "An account with this email already exists."));
    }

    @PostMapping("/accounts/{accountId}/lock")
    @Operation(summary = "Lock the Account: ends all its Sessions at once and bars sign-in. Its Holds and Pending "
            + "Orders run to their deadlines and its Published Events stay on sale. Admins cannot be locked")
    ManagedAccountView lock(@AuthenticationPrincipal SignedInAccount admin, @PathVariable long accountId) {
        locks.lock(admin.id(), accountId);
        return ManagedAccountView.find(jdbc, accountId).orElseThrow(NotFound::new);
    }

    @PostMapping("/accounts/{accountId}/unlock")
    @Operation(summary = "Unlock the Account so it can sign in again")
    ManagedAccountView unlock(@AuthenticationPrincipal SignedInAccount admin, @PathVariable long accountId) {
        locks.unlock(admin.id(), accountId);
        return ManagedAccountView.find(jdbc, accountId).orElseThrow(NotFound::new);
    }

    /** Surrounding spaces are not part of an email or name. */
    record OrganizerRequest(@NotBlank @Email @Size(max = 254) String email,
                            @NotBlank @Size(max = 100) String fullName,
                            @AccountPassword String temporaryPassword) {

        OrganizerRequest {
            email = email == null ? null : email.strip();
            fullName = fullName == null ? null : fullName.strip();
        }
    }
}

package com.ticketbooking.identity;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** An authenticated request whose principal is the {@link SignedInAccount}, with its Role as its one authority. */
final class AccountAuthentication extends AbstractAuthenticationToken {

    private final SignedInAccount account;

    AccountAuthentication(SignedInAccount account) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
        this.account = account;
        setAuthenticated(true);
    }

    @Override
    public SignedInAccount getPrincipal() {
        return account;
    }

    @Override
    public Object getCredentials() {
        return "";
    }
}

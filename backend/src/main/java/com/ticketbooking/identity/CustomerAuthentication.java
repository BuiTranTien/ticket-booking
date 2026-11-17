package com.ticketbooking.identity;

import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;

/** An authenticated request whose principal is the {@link SignedInCustomer}. */
final class CustomerAuthentication extends AbstractAuthenticationToken {

    private final SignedInCustomer customer;

    CustomerAuthentication(SignedInCustomer customer) {
        super(List.of());
        this.customer = customer;
        setAuthenticated(true);
    }

    @Override
    public SignedInCustomer getPrincipal() {
        return customer;
    }

    @Override
    public Object getCredentials() {
        return "";
    }
}

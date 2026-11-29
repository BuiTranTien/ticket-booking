package com.ticketbooking.identity;

import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Public discovery, private booking (ADR 0002), each Role to its own endpoints (ADR 0006).
 * Browsing, Event images, the API documentation, registration and the sign-in endpoints are open;
 * every other endpoint requires the Bearer access token of an active session, so an action added
 * later is private unless it is deliberately opened here. Only Customers reach the booking
 * endpoints (Holds, Orders, payments, Tickets), only Organizers the Organizer endpoints and only
 * Admins the Admin endpoints; any other Role gets 403.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, JwtDecoder accessTokenDecoder) throws Exception {
        return http
                // No cookie authenticates a booking action, the Bearer header does. The refresh
                // cookie is SameSite=Strict, so other sites cannot refresh or end a session with it.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/events", "/api/events/*", "/api/cities", "/api/shows/*",
                                "/api/system/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/docs", "/api/docs/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/images/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/sign-in", "/api/auth/refresh",
                                "/api/auth/logout")
                        .permitAll()
                        .requestMatchers("/api/holds", "/api/holds/**", "/api/orders", "/api/orders/**",
                                "/api/payment-attempts/**", "/api/tickets", "/api/tickets/**")
                        .hasRole(Role.CUSTOMER.name())
                        .requestMatchers("/api/organizer/**").hasRole(Role.ORGANIZER.name())
                        .requestMatchers("/api/admin/**").hasRole(Role.ADMIN.name())
                        .anyRequest().authenticated())
                .oauth2ResourceServer(server -> server.bearerTokenResolver(bearerTokenOutsideSignIn()).jwt(jwt -> jwt
                        .decoder(accessTokenDecoder)
                        .jwtAuthenticationConverter(token -> new AccountAuthentication(AccessTokens.account(token)))))
                .build();
    }

    /**
     * Registration, sign-in, refresh and logout work without an access token, so a stale one sent
     * along (expired, or of a revoked session) is ignored there instead of refusing the request.
     */
    private static BearerTokenResolver bearerTokenOutsideSignIn() {
        DefaultBearerTokenResolver bearer = new DefaultBearerTokenResolver();
        return request -> request.getRequestURI().startsWith("/api/auth/") ? null : bearer.resolve(request);
    }

    @Bean
    JwtDecoder accessTokenDecoder(AccessTokens accessTokens, AccountSessions sessions, Clock clock) {
        return accessTokens.decoder(clock, sessions::isActive);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}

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
 * Public discovery, private booking (ADR 0002). Browsing, the API documentation, registration and
 * the sign-in endpoints are open; every other endpoint requires the Bearer access token of an
 * active session, so a booking action added later is private unless it is deliberately opened here.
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
                        .requestMatchers(HttpMethod.GET, "/api/events", "/api/cities", "/api/shows/*", "/api/system/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/docs", "/api/docs/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/sign-in", "/api/auth/refresh",
                                "/api/auth/logout")
                        .permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(server -> server.bearerTokenResolver(bearerTokenOutsideSignIn()).jwt(jwt -> jwt
                        .decoder(accessTokenDecoder)
                        .jwtAuthenticationConverter(token -> new CustomerAuthentication(AccessTokens.customer(token)))))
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

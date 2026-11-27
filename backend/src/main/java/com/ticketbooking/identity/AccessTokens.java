package com.ticketbooking.identity;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/**
 * Signed JWT access tokens naming an Account ({@code sub}), its Role ({@code role}) and the session
 * they were issued for ({@code sid}). A Role never changes (ADR 0006), so the token may carry it. The signing key is generated at startup, so a restart only costs a refresh. A
 * valid signature and expiry are not enough: a token is accepted only while its session is
 * active, which is what makes logout immediate (ADR 0002).
 */
@Component
class AccessTokens {

    static final Duration LIFETIME = Duration.ofMinutes(15);
    private static final String SESSION_CLAIM = "sid";
    private static final String ROLE_CLAIM = "role";
    private static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;

    private final SecretKey key = newKey();
    private final JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));

    String issue(long accountId, Role role, UUID sessionId, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(Long.toString(accountId))
                .claim(ROLE_CLAIM, role.name())
                .claim(SESSION_CLAIM, sessionId.toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(ALGORITHM).build(), claims)).getTokenValue();
    }

    /** Accepts tokens signed here, unexpired by {@code clock}, whose session {@code isActive}. */
    JwtDecoder decoder(Clock clock, Predicate<UUID> isActive) {
        JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ZERO);
        expiry.setClock(clock);
        OAuth2TokenValidator<Jwt> hasExpiry = token -> token.getExpiresAt() != null
                ? OAuth2TokenValidatorResult.success()
                : invalid("The token has no expiry");
        OAuth2TokenValidator<Jwt> hasRole = token -> role(token) != null
                ? OAuth2TokenValidatorResult.success()
                : invalid("The token has no Role");
        OAuth2TokenValidator<Jwt> activeSession = token -> {
            UUID session = sessionId(token);
            return session != null && isActive.test(session)
                    ? OAuth2TokenValidatorResult.success()
                    : invalid("The session has ended");
        };
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(ALGORITHM).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(hasExpiry, hasRole, expiry, activeSession)));
        return decoder;
    }

    static SignedInAccount account(Jwt token) {
        return new SignedInAccount(Long.parseLong(token.getSubject()), sessionId(token), role(token));
    }

    private static Role role(Jwt token) {
        String role = token.getClaimAsString(ROLE_CLAIM);
        try {
            return role == null ? null : Role.valueOf(role);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static UUID sessionId(Jwt token) {
        String sid = token.getClaimAsString(SESSION_CLAIM);
        try {
            return sid == null ? null : UUID.fromString(sid);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static OAuth2TokenValidatorResult invalid(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", description, null));
    }

    private static SecretKey newKey() {
        try {
            KeyGenerator generator = KeyGenerator.getInstance("HmacSHA256");
            generator.init(256);
            return generator.generateKey();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

package com.example.courtbooking.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Issues and verifies short-lived access tokens (signed JWT, HS256).
 * Refresh tokens are NOT JWTs: they are random opaque strings stored (hashed) in the DB,
 * so they can be revoked on logout. See AuthService.
 */
@Service
public class JwtService {

    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_UID = "uid";

    private final SecretKey key;
    private final JwtProperties props;
    private final Clock clock;

    public JwtService(JwtProperties props, Clock clock) {
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(props.secret());
        } catch (RuntimeException e) {
            // Typically the env variable is missing and the literal "${JWT_SECRET}" arrived here
            throw new IllegalStateException(
                    "app.jwt.secret (env JWT_SECRET) is missing or not valid Base64", e);
        }
        if (keyBytes.length < 32) {
            throw new IllegalStateException("app.jwt.secret must be at least 256 bits (32 bytes) once Base64-decoded");
        }
        this.key = Keys.hmacShaKeyFor(keyBytes);
        this.props = props;
        this.clock = clock;
    }

    public String generateAccessToken(UserPrincipal user) {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(user.email())
                .claim(CLAIM_UID, user.id())
                .claim(CLAIM_ROLE, user.role())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(props.accessTokenTtl())))
                .signWith(key)
                .compact();
    }

    /** Returns the subject (email) if the token is well-formed, correctly signed and not expired. */
    public Optional<String> validateAndGetSubject(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return Optional.ofNullable(claims.getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public long accessTokenTtlSeconds() {
        return props.accessTokenTtl().toSeconds();
    }
}

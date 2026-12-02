package com.example.courtbooking.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "ZGV2LW9ubHktc2VjcmV0LWNoYW5nZS1tZS1pbi1wcm9kdWN0aW9uLTEyMzQ1Njc4OTA=";
    private static final String OTHER_SECRET = "YW5vdGhlci1zZWNyZXQta2V5LXRoYXQtaXMtbG9uZy1lbm91Z2gtMTIzNDU2Nzg5MA==";
    private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");
    private static final UserPrincipal USER = new UserPrincipal(1L, "a@b.com", "hash", "USER");

    private static JwtService service(String secret, Instant now) {
        var props = new JwtProperties(secret, Duration.ofMinutes(15), Duration.ofDays(7));
        return new JwtService(props, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void validTokenReturnsSubject() {
        JwtService jwt = service(SECRET, T0);
        String token = jwt.generateAccessToken(USER);

        assertThat(jwt.validateAndGetSubject(token)).contains("a@b.com");
    }

    @Test
    void expiredTokenIsRejected() {
        String token = service(SECRET, T0).generateAccessToken(USER);
        JwtService later = service(SECRET, T0.plus(Duration.ofMinutes(16)));

        assertThat(later.validateAndGetSubject(token)).isEmpty();
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        String forged = service(OTHER_SECRET, T0).generateAccessToken(USER);

        assertThat(service(SECRET, T0).validateAndGetSubject(forged)).isEmpty();
    }

    @Test
    void garbageTokenIsRejected() {
        assertThat(service(SECRET, T0).validateAndGetSubject("not-a-jwt")).isEmpty();
    }

    @Test
    void missingSecretPlaceholderFailsWithClearMessage() {
        assertThatThrownBy(() -> service("${JWT_SECRET}", T0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void shortSecretFailsFast() {
        assertThatThrownBy(() -> service("c2hvcnQ=", T0)).isInstanceOf(IllegalStateException.class);
    }
}

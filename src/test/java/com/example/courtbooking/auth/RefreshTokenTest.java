package com.example.courtbooking.auth;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshTokenTest {

    @Test
    void notExpiredWhenNowIsBeforeExpiry() {
        // Arrange: token hết hạn lúc 08:00
        RefreshToken token = RefreshToken.builder()
                .expiresAt(Instant.parse("2026-12-01T08:00:00Z"))
                .build();
        Instant now = Instant.parse("2026-12-01T07:59:00Z"); // bây giờ là 07:59, còn 1 phút

        // Act: hỏi token "bạn hết hạn chưa?"
        boolean expired = token.isExpired(now);

        // Assert: chưa hết hạn
        assertThat(expired).isFalse();
    }

    @Test
    void expiredWhenNowIsAfterExpiry() {
        // Arrange: token hết hạn lúc 08:00
        RefreshToken token = RefreshToken.builder()
                .expiresAt(Instant.parse("2026-12-01T08:00:00Z"))
                .build();
        Instant now = Instant.parse("2026-12-01T08:01:00Z"); // bây giờ là 08:01, đã quá hạn

        // Act: hỏi token "bạn hết hạn chưa?"
        boolean expired = token.isExpired(now);

        // Assert: đã hết hạn
        assertThat(expired).isTrue();
    }

    @Test
    void expiredWhenNowIsExactlyAtExpiry() {
        // Arrange: token hết hạn lúc 08:00
        RefreshToken token = RefreshToken.builder()
                .expiresAt(Instant.parse("2026-12-01T08:00:00Z"))
                .build();
        Instant now = Instant.parse("2026-12-01T08:00:00Z"); // bây giờ là 08:00, đúng lúc hết hạn
        // Act: hỏi token "bạn hết hạn chưa?"
        boolean expired = token.isExpired(now);

        // Assert: đã hết hạn
        assertThat(expired).isTrue();
    }
}

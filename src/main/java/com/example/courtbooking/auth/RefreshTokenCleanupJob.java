package com.example.courtbooking.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * Expired refresh tokens are useless but stay in the table when users never log out.
 * Deleting them nightly keeps refresh_tokens small.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RefreshTokenCleanupJob {

    private final RefreshTokenRepository refreshTokenRepository;
    private final Clock clock;

    @Scheduled(cron = "${app.jwt.cleanup-cron}", zone = "${app.booking.zone}")
    @Transactional
    public void run() {
        int deleted = refreshTokenRepository.deleteExpired(clock.instant());
        if (deleted > 0) {
            log.info("Deleted {} expired refresh token(s)", deleted);
        }
    }
}

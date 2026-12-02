package com.example.courtbooking.booking;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every minute (app.booking.expiry-check-interval), cancels PENDING bookings older than
 * app.booking.pending-timeout (15 minutes), releasing their slots.
 *
 * fixedDelay (not fixedRate): the next run starts one interval after the previous run ENDS,
 * so runs never overlap even if one is slow.
 *
 * If the app runs on several servers, each one runs this job. That is safe here because the
 * UPDATE is idempotent; for jobs that must run exactly once, a lock such as ShedLock is needed.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BookingExpiryJob {

    private final BookingService bookingService;

    @Scheduled(fixedDelayString = "${app.booking.expiry-check-interval}",
            initialDelayString = "${app.booking.expiry-check-interval}")
    public void run() {
        int cancelled = bookingService.expireStalePending();
        if (cancelled > 0) {
            log.info("Auto-cancelled {} PENDING booking(s) older than the pending timeout", cancelled);
        }
    }
}

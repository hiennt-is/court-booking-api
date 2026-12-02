package com.example.courtbooking.auth;

import com.example.courtbooking.common.exception.TooManyRequestsException;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Brute-force protection for login, with three counters (defaults in application.yml):
 * <pre>
 *   key            limit   stops                                          locks
 *   email + IP       5     one machine guessing one user's password       only that machine
 *   IP              20     one machine trying many emails                 that machine
 *   email           50     many machines guessing one user's password     that email everywhere
 * </pre>
 * Why not simply "5 failures per email"? Then anyone who knows your email could lock you out by
 * typing a wrong password 5 times. Keying the low limit by email + IP means an attacker only locks
 * their own machine; locking the real owner out needs 50 failures, i.e. about 10 different IPs.
 *
 * While a key is locked even the correct password is refused, otherwise guessing could continue.
 *
 * Trade-offs:
 * <ul>
 *   <li>Counters live in memory: reset on restart, not shared between servers (use Redis to scale out).</li>
 *   <li>Behind Nginx the client IP must come from X-Forwarded-For
 *       ({@code server.forward-headers-strategy=native}), or every user shares Nginx's IP.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    /** Failures counted since {@code windowStart}; {@code lockedUntil} is null when not locked. */
    private record Counter(int failures, Instant windowStart, Instant lockedUntil) {
    }

    private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<>();
    private final LoginProtectionProperties props;
    private final Clock clock;

    /** Throws 429 if this email+IP, this IP or this email is currently locked. */
    public void checkAllowed(String email, String ip) {
        Instant now = clock.instant();
        long waitSeconds = Math.max(secondsLocked(pairKey(email, ip), now),
                Math.max(secondsLocked(ipKey(ip), now), secondsLocked(emailKey(email), now)));
        if (waitSeconds > 0) {
            throw new TooManyRequestsException(
                    "Too many failed login attempts. Try again in " + toMinutes(waitSeconds) + " minute(s)",
                    waitSeconds);
        }
    }

    public void recordFailure(String email, String ip) {
        Instant now = clock.instant();
        increment(pairKey(email, ip), props.maxFailuresPerEmailAndIp(), now);
        increment(ipKey(ip), props.maxFailuresPerIp(), now);
        increment(emailKey(email), props.maxFailuresPerEmail(), now);
    }

    /**
     * A correct password clears only the email+IP counter of that machine. The IP and email-wide
     * counters stay, so an attacker cannot reset them by logging into their own account between
     * guesses, and the owner's login does not wipe evidence of a distributed attack.
     */
    public void recordSuccess(String email, String ip) {
        counters.remove(pairKey(email, ip));
    }

    /** Drops expired counters so the map cannot grow forever (e.g. an attacker trying random emails). */
    @Scheduled(fixedDelayString = "PT10M")
    public void evictExpired() {
        Instant now = clock.instant();
        counters.values().removeIf(c -> isExpired(c, now));
    }

    int trackedKeys() {
        return counters.size();
    }

    // compute() is atomic per key, so two parallel failures can't both read "4" and write "5".
    private void increment(String key, int maxFailures, Instant now) {
        counters.compute(key, (k, c) -> {
            if (c == null || isExpired(c, now)) {
                c = new Counter(0, now, null);
            }
            int failures = c.failures() + 1;
            Instant lockedUntil = failures >= maxFailures ? now.plus(props.lockDuration()) : c.lockedUntil();
            return new Counter(failures, c.windowStart(), lockedUntil);
        });
    }

    private long secondsLocked(String key, Instant now) {
        Counter c = counters.get(key);
        if (c == null || c.lockedUntil() == null || !now.isBefore(c.lockedUntil())) {
            return 0;
        }
        // Round UP: a client told to wait 899s while 899.6s remain would retry while still locked
        long millis = Duration.between(now, c.lockedUntil()).toMillis();
        return (millis + 999) / 1000;
    }

    /** A lock that has ended, or a window that has passed without a lock, starts over from zero. */
    private boolean isExpired(Counter c, Instant now) {
        if (c.lockedUntil() != null) {
            return !now.isBefore(c.lockedUntil());
        }
        return !now.isBefore(c.windowStart().plus(props.window()));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase();
    }

    private static String pairKey(String email, String ip) {
        return "pair:" + normalize(email) + "|" + ip;
    }

    private static String ipKey(String ip) {
        return "ip:" + ip;
    }

    private static String emailKey(String email) {
        return "email:" + normalize(email);
    }

    private static long toMinutes(long seconds) {
        return (seconds + 59) / 60;
    }
}

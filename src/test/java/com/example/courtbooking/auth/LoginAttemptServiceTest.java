package com.example.courtbooking.auth;

import com.example.courtbooking.common.exception.TooManyRequestsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginAttemptServiceTest {

    /** A clock the test can move forward, to check what happens after 15 minutes without waiting. */
    static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    private static final String VICTIM = "victim@test.com";
    private static final String ATTACKER_IP = "203.0.113.7";
    private static final String VICTIM_IP = "198.51.100.1";

    MutableClock clock;
    LoginAttemptService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        // 5 per email+IP, 20 per IP, 50 per email, 15-minute window and lock
        service = new LoginAttemptService(
                new LoginProtectionProperties(5, 20, 50, Duration.ofMinutes(15), Duration.ofMinutes(15)), clock);
    }

    private void fail(int times, String email, String ip) {
        for (int i = 0; i < times; i++) {
            service.recordFailure(email, ip);
        }
    }

    private void assertAllowed(String email, String ip) {
        assertThatCode(() -> service.checkAllowed(email, ip)).doesNotThrowAnyException();
    }

    private void assertLocked(String email, String ip) {
        assertThatThrownBy(() -> service.checkAllowed(email, ip)).isInstanceOf(TooManyRequestsException.class);
    }

    // ── email + IP (low limit, local lock) ─────────────────────

    @Test
    void fourFailuresAreStillAllowed() {
        fail(4, VICTIM, ATTACKER_IP);

        assertAllowed(VICTIM, ATTACKER_IP);
    }

    @Test
    void fifthFailureLocksThatMachineFor15Minutes() {
        fail(5, VICTIM, ATTACKER_IP);

        assertThatThrownBy(() -> service.checkAllowed(VICTIM, ATTACKER_IP))
                .isInstanceOf(TooManyRequestsException.class)
                .hasMessageContaining("15 minute")
                .satisfies(e -> assertThat(((TooManyRequestsException) e).getRetryAfterSeconds()).isEqualTo(900));
    }

    @Test
    void attackerCannotLockTheOwnerOutFromAnotherMachine() {
        // The weakness this design fixes: 5 wrong passwords used to lock the account for everyone
        fail(5, VICTIM, ATTACKER_IP);

        assertLocked(VICTIM, ATTACKER_IP);   // the attacker's machine is locked
        assertAllowed(VICTIM, VICTIM_IP);    // the real owner at home can still log in
    }

    @Test
    void emailIsCaseInsensitive() {
        fail(5, VICTIM, ATTACKER_IP);

        assertLocked("VICTIM@Test.com", ATTACKER_IP);
    }

    @Test
    void lockExpiresAndCountingStartsOver() {
        fail(5, VICTIM, ATTACKER_IP);
        clock.advance(Duration.ofMinutes(15));

        assertAllowed(VICTIM, ATTACKER_IP);
        fail(4, VICTIM, ATTACKER_IP);   // a fresh budget of 5, not an immediate re-lock
        assertAllowed(VICTIM, ATTACKER_IP);
    }

    @Test
    void failuresOlderThanTheWindowAreForgotten() {
        fail(4, VICTIM, ATTACKER_IP);
        clock.advance(Duration.ofMinutes(16));
        fail(1, VICTIM, ATTACKER_IP);

        assertAllowed(VICTIM, ATTACKER_IP);
    }

    @Test
    void successfulLoginResetsOnlyThatMachinesCounter() {
        fail(4, VICTIM, VICTIM_IP);   // the owner mistyped 4 times...
        service.recordSuccess(VICTIM, VICTIM_IP);   // ...then got it right
        fail(4, VICTIM, VICTIM_IP);

        assertAllowed(VICTIM, VICTIM_IP);
    }

    // ── IP (many emails from one machine) ─────────────────────

    @Test
    void oneIpTryingManyEmailsIsLockedAfter20Failures() {
        for (int i = 0; i < 20; i++) {
            service.recordFailure("user" + i + "@test.com", ATTACKER_IP);   // 1 failure per email
        }

        assertLocked("brand-new@test.com", ATTACKER_IP);
        assertAllowed("brand-new@test.com", VICTIM_IP);   // other machines unaffected
    }

    @Test
    void successDoesNotResetTheIpCounter() {
        // An attacker can't clear the IP counter by logging into their own account between guesses
        for (int i = 0; i < 19; i++) {
            service.recordFailure("user" + i + "@test.com", ATTACKER_IP);
        }
        service.recordSuccess("attacker@test.com", ATTACKER_IP);
        service.recordFailure("user19@test.com", ATTACKER_IP);

        assertLocked("anyone@test.com", ATTACKER_IP);
    }

    // ── email across all IPs (distributed attack) ─────────────

    @Test
    void distributedAttackOnOneAccountIsStoppedAt50Failures() {
        // 10 machines x 5 failures each (each machine stops at its own email+IP limit)
        for (int machine = 0; machine < 10; machine++) {
            fail(5, VICTIM, "10.0.0." + machine);
        }

        // Now the account itself is protected from every IP, including brand new ones
        assertLocked(VICTIM, "10.0.0.99");
        assertLocked(VICTIM, VICTIM_IP);
        // Other accounts are not affected
        assertAllowed("someone-else@test.com", VICTIM_IP);
    }

    @Test
    void fewerThan50FailuresAcrossIpsDoNotLockTheOwner() {
        for (int machine = 0; machine < 9; machine++) {
            fail(5, VICTIM, "10.0.0." + machine);   // 45 failures in total
        }

        assertAllowed(VICTIM, VICTIM_IP);
    }

    @Test
    void ownerLoginDoesNotWipeTheEmailWideCounter() {
        for (int machine = 0; machine < 9; machine++) {
            fail(5, VICTIM, "10.0.0." + machine);   // 45
        }
        service.recordSuccess(VICTIM, VICTIM_IP);
        fail(5, VICTIM, "10.0.0.9");   // 50

        assertLocked(VICTIM, VICTIM_IP);
    }

    // ── memory ─────────────────────────────────────────────────

    @Test
    void expiredCountersAreEvictedSoMemoryDoesNotGrowForever() {
        fail(1, VICTIM, ATTACKER_IP);
        assertThat(service.trackedKeys()).isEqualTo(3);   // email+ip, ip, email

        clock.advance(Duration.ofMinutes(16));
        service.evictExpired();

        assertThat(service.trackedKeys()).isZero();
    }
}

package com.example.courtbooking.auth;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/** Binds {@code app.security.login.*}: brute-force protection for POST /api/auth/login. */
@Validated
@ConfigurationProperties(prefix = "app.security.login")
public record LoginProtectionProperties(
        /* Failures for one email FROM ONE IP. Stops one machine guessing one password, and only
           locks that machine: the real owner on another IP can still log in. */
        @Min(1) int maxFailuresPerEmailAndIp,
        /* Failures from one IP across all emails ("credential stuffing" from one machine). */
        @Min(1) int maxFailuresPerIp,
        /* Failures for one email across ALL IPs. Much higher, so locking a victim out needs many
           machines, while a distributed guessing attack on one account is still stopped. */
        @Min(1) int maxFailuresPerEmail,
        /* Failures are counted within this window. */
        @NotNull Duration window,
        /* How long a locked key must wait. */
        @NotNull Duration lockDuration
) {
}

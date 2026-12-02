package com.example.courtbooking.booking;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.ZoneId;

/** Binds {@code app.booking.*} from application.yml. */
@Validated
@ConfigurationProperties(prefix = "app.booking")
public record BookingProperties(
        /* Time zone the courts are in. Dates and times from clients are read in this zone. */
        @NotNull ZoneId zone,
        /* Longest single booking, in hours. */
        @Min(1) int maxHours,
        /* How many days ahead a user may book. */
        @Min(1) int maxDaysAhead,
        /* A PENDING booking not confirmed within this time is cancelled automatically. */
        @NotNull Duration pendingTimeout
) {
}

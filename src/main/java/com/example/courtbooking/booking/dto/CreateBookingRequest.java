package com.example.courtbooking.booking.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Example: {"courtId": 1, "date": "2026-12-05", "startTime": "08:00", "endTime": "10:00"}.
 * Date and times are local to the courts (app.booking.zone), as a customer would say them.
 */
public record CreateBookingRequest(
        @NotNull Long courtId,
        @NotNull LocalDate date,
        @NotNull LocalTime startTime,
        @NotNull LocalTime endTime
) {
    @AssertTrue(message = "startTime must be before endTime")
    public boolean isStartBeforeEnd() {
        if (startTime == null || endTime == null) {
            return true; // @NotNull reports the missing field
        }
        return startTime.isBefore(endTime);
    }
}

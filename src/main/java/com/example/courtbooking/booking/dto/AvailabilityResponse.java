package com.example.courtbooking.booking.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** One-hour slots of one court on one day, each marked AVAILABLE, BOOKED or PAST. */
public record AvailabilityResponse(
        Long courtId,
        LocalDate date,
        LocalTime openTime,
        LocalTime closeTime,
        List<Slot> slots
) {
    public enum SlotStatus {
        AVAILABLE,
        BOOKED,
        PAST
    }

    public record Slot(LocalTime start, LocalTime end, SlotStatus status) {
    }
}

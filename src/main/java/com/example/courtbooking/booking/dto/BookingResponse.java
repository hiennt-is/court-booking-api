package com.example.courtbooking.booking.dto;

import com.example.courtbooking.booking.Booking;
import com.example.courtbooking.booking.BookingStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Times are returned with their offset, e.g. "2026-12-05T08:00:00+07:00", so they are unambiguous. */
public record BookingResponse(
        Long id,
        Long courtId,
        String courtName,
        Long userId,
        String userEmail,
        OffsetDateTime startTime,
        OffsetDateTime endTime,
        BigDecimal totalPrice,
        BookingStatus status,
        Instant createdAt
) {
    public static BookingResponse from(Booking b, ZoneId zone) {
        return new BookingResponse(
                b.getId(),
                b.getCourt().getId(),
                b.getCourt().getName(),
                b.getUser().getId(),
                b.getUser().getEmail(),
                b.getStartTime().atZone(zone).toOffsetDateTime(),
                b.getEndTime().atZone(zone).toOffsetDateTime(),
                b.getTotalPrice(),
                b.getStatus(),
                b.getCreatedAt());
    }
}

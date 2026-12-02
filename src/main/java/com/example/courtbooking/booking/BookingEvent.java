package com.example.courtbooking.booking;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Published by BookingService when a booking is created or changes status.
 * It carries plain values (not entities), because listeners run after the transaction
 * has ended, possibly on another thread, where lazy JPA fields can no longer be loaded.
 */
public record BookingEvent(
        Type type,
        Long bookingId,
        String userEmail,
        String userFullName,
        String courtName,
        OffsetDateTime startTime,
        OffsetDateTime endTime,
        BigDecimal totalPrice
) {
    public enum Type {
        CREATED,
        CONFIRMED,
        REJECTED,
        CANCELLED
    }
}

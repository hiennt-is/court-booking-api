package com.example.courtbooking.court.dto;

import java.math.BigDecimal;
import java.time.LocalTime;

import com.example.courtbooking.court.CourtType;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CourtRequest(
        @NotBlank @Size(max = 100) String name,

        @NotNull CourtType type,

        @NotNull @DecimalMin(value = "0.0") @Digits(integer = 10, fraction = 2) BigDecimal pricePerHour,

        @NotNull LocalTime openTime,

        @NotNull LocalTime closeTime) {
    @AssertTrue(message = "openTime must be before closeTime")
    public boolean isOpenTimeBeforeCloseTime() {
        if (openTime == null || closeTime == null) {
            return true;
        }
        return openTime.isBefore(closeTime);
    }
}

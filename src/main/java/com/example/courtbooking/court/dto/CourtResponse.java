package com.example.courtbooking.court.dto;

import java.math.BigDecimal;
import java.time.LocalTime;

import com.example.courtbooking.court.Court;
import com.example.courtbooking.court.CourtType;

public record CourtResponse(
        Long id,
        String name,
        CourtType type,
        BigDecimal pricePerHour,
        LocalTime openTime,
        LocalTime closeTime,
        String imageUrl,
        boolean active) {
    /**
     * @param imageUrl URL built by StorageService from the image key stored in the DB
     *                 (null if the court has no image)
     */
    public static CourtResponse from(Court court, String imageUrl) {
        return new CourtResponse(
                court.getId(),
                court.getName(),
                court.getType(),
                court.getPricePerHour(),
                court.getOpenTime(),
                court.getCloseTime(),
                imageUrl,
                court.isActive());
    }
}

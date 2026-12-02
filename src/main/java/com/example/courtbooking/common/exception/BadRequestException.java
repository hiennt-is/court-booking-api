package com.example.courtbooking.common.exception;

/** Maps to HTTP 400 for business-rule violations that Bean Validation cannot express. */
public class BadRequestException extends RuntimeException {
    public BadRequestException(String message) {
        super(message);
    }
}

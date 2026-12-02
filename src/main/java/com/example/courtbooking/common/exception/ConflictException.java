package com.example.courtbooking.common.exception;

/** Maps to HTTP 409, e.g. email already registered or time slot already booked. */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}

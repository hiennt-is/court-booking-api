package com.example.courtbooking.common.exception;

/** Maps to HTTP 401 when a refresh token is unknown, expired or already used. */
public class InvalidTokenException extends RuntimeException {
    public InvalidTokenException(String message) {
        super(message);
    }
}

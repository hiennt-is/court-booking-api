package com.example.courtbooking.common;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/** The error mappings that only fire in rare races, so they are hard to reach through the API. */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/bookings");

    @Test
    void exclusionConstraintViolationBecomes409SlotTaken() {
        var cause = new SQLException(
                "ERROR: conflicting key value violates exclusion constraint \"bookings_no_overlap\"", "23P01");
        var ex = new DataIntegrityViolationException("could not execute statement", cause);

        ResponseEntity<ApiError> res = handler.handleDataIntegrity(ex, request);

        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().message()).isEqualTo("This time slot is already booked");
    }

    @Test
    void otherConstraintViolationBecomesGeneric409() {
        var ex = new DataIntegrityViolationException("x",
                new SQLException("duplicate key value violates unique constraint \"users_email_key\"", "23505"));

        ResponseEntity<ApiError> res = handler.handleDataIntegrity(ex, request);

        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().message()).isEqualTo("Request conflicts with existing data");
    }

    @Test
    void deadlockBecomes409Retry() {
        ResponseEntity<ApiError> res = handler.handleLockFailure(
                new CannotAcquireLockException("deadlock detected"), request);

        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().message()).contains("retry");
    }

    @Test
    void optimisticLockFailureBecomes409() {
        ResponseEntity<ApiError> res = handler.handleOptimisticLock(
                new ObjectOptimisticLockingFailureException("Booking", 1L), request);

        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().path()).isEqualTo("/api/bookings");
    }
}

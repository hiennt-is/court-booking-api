package com.example.courtbooking.booking;

import com.example.courtbooking.booking.dto.AvailabilityResponse;
import com.example.courtbooking.booking.dto.BookingResponse;
import com.example.courtbooking.booking.dto.CreateBookingRequest;
import com.example.courtbooking.common.PageResponse;
import com.example.courtbooking.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@Tag(name = "Booking")
@RestController
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;

    // ── Public ──────────────────────────────────────────

    @Operation(summary = "Hourly slots of a court on a date: AVAILABLE, BOOKED or PAST (public)")
    @GetMapping("/api/courts/{courtId}/availability")
    public AvailabilityResponse availability(
            @PathVariable Long courtId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return bookingService.availability(courtId, date);
    }

    // ── Logged-in user ─────────────────────────────────

    @Operation(summary = "Book a court. 409 if the slot is already taken")
    @PostMapping("/api/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    public BookingResponse create(@Valid @RequestBody CreateBookingRequest req,
                                  @AuthenticationPrincipal UserPrincipal principal) {
        return bookingService.create(req, principal);
    }

    @Operation(summary = "My bookings, newest first")
    @GetMapping("/api/bookings/me")
    public PageResponse<BookingResponse> myBookings(
            @AuthenticationPrincipal UserPrincipal principal,
            @ParameterObject @PageableDefault(size = 10, sort = "startTime", direction = Sort.Direction.DESC)
            Pageable pageable) {
        return bookingService.myBookings(principal, pageable);
    }

    @Operation(summary = "Cancel a booking (owner or ADMIN). The slot becomes free again")
    @PostMapping("/api/bookings/{id}/cancel")
    public BookingResponse cancel(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return bookingService.cancel(id, principal);
    }

    // ── ADMIN ───────────────────────────────────────────

    @Operation(summary = "All bookings, optionally filtered by status (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/api/bookings")
    public PageResponse<BookingResponse> all(
            @RequestParam(required = false) BookingStatus status,
            @ParameterObject @PageableDefault(size = 10, sort = "startTime", direction = Sort.Direction.DESC)
            Pageable pageable) {
        return bookingService.all(status, pageable);
    }

    @Operation(summary = "Confirm a PENDING booking (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/bookings/{id}/confirm")
    public BookingResponse confirm(@PathVariable Long id) {
        return bookingService.confirm(id);
    }

    @Operation(summary = "Reject a PENDING booking (ADMIN)")
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/bookings/{id}/reject")
    public BookingResponse reject(@PathVariable Long id) {
        return bookingService.reject(id);
    }
}

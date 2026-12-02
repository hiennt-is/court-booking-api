package com.example.courtbooking.booking;

import com.example.courtbooking.booking.dto.AvailabilityResponse;
import com.example.courtbooking.booking.dto.AvailabilityResponse.Slot;
import com.example.courtbooking.booking.dto.AvailabilityResponse.SlotStatus;
import com.example.courtbooking.booking.dto.BookingResponse;
import com.example.courtbooking.booking.dto.CreateBookingRequest;
import com.example.courtbooking.common.PageResponse;
import com.example.courtbooking.common.exception.BadRequestException;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.common.exception.NotFoundException;
import com.example.courtbooking.court.Court;
import com.example.courtbooking.court.CourtRepository;
import com.example.courtbooking.security.UserPrincipal;
import com.example.courtbooking.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepository bookingRepository;
    private final CourtRepository courtRepository;
    private final UserRepository userRepository;
    private final BookingProperties props;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    /**
     * Creates a PENDING booking. Double booking is prevented in two layers:
     * <ol>
     *   <li>App: lock the court row (SELECT ... FOR UPDATE) so concurrent bookings of the same
     *       court run one at a time, then check for an overlapping booking -> 409.</li>
     *   <li>DB: the bookings_no_overlap exclusion constraint (V2 migration) rejects any overlap
     *       that still gets through; GlobalExceptionHandler turns that into 409 as well.</li>
     * </ol>
     */
    @Transactional
    public BookingResponse create(CreateBookingRequest req, UserPrincipal principal) {
        // 1. Lock the court. A second request for the same court waits here until we commit.
        Court court = courtRepository.findActiveByIdForUpdate(req.courtId())
                .orElseThrow(() -> new NotFoundException("Court not found with id: " + req.courtId()));

        // 2. Business rules
        LocalTime start = req.startTime();
        LocalTime end = req.endTime();
        if (!isWholeHour(start) || !isWholeHour(end)) {
            throw new BadRequestException("Bookings must start and end on the hour, e.g. 08:00");
        }
        long hours = ChronoUnit.HOURS.between(start, end);
        if (hours > props.maxHours()) {
            throw new BadRequestException("A booking can be at most " + props.maxHours() + " hours");
        }
        if (start.isBefore(court.getOpenTime()) || end.isAfter(court.getCloseTime())) {
            throw new BadRequestException("Court is open from " + court.getOpenTime()
                    + " to " + court.getCloseTime());
        }

        Instant startAt = req.date().atTime(start).atZone(props.zone()).toInstant();
        Instant endAt = req.date().atTime(end).atZone(props.zone()).toInstant();
        Instant now = clock.instant();
        if (!startAt.isAfter(now)) {
            throw new BadRequestException("Cannot book a time in the past");
        }
        LocalDate lastBookableDay = LocalDate.now(clock.withZone(props.zone())).plusDays(props.maxDaysAhead());
        if (req.date().isAfter(lastBookableDay)) {
            throw new BadRequestException("Bookings can be made at most " + props.maxDaysAhead() + " days ahead");
        }

        // 3. Overlap check. Safe because we hold the court lock: nobody else can insert a booking
        //    for this court between this check and our INSERT.
        if (bookingRepository.existsOverlapping(court.getId(), startAt, endAt, BookingStatus.CANCELLED)) {
            throw new ConflictException("This time slot is already booked");
        }

        // 4. Save
        Booking booking = bookingRepository.save(Booking.builder()
                .user(userRepository.getReferenceById(principal.id()))
                .court(court)
                .startTime(startAt)
                .endTime(endAt)
                .totalPrice(court.getPricePerHour().multiply(BigDecimal.valueOf(hours)))
                .status(BookingStatus.PENDING)
                .build());
        publish(BookingEvent.Type.CREATED, booking);   // email is sent only after COMMIT
        return toResponse(booking);
    }

    @Transactional(readOnly = true)
    public PageResponse<BookingResponse> myBookings(UserPrincipal principal, Pageable pageable) {
        return PageResponse.from(bookingRepository.findByUserId(principal.id(), pageable).map(this::toResponse));
    }

    /** ADMIN: all bookings, optionally only one status. */
    @Transactional(readOnly = true)
    public PageResponse<BookingResponse> all(BookingStatus status, Pageable pageable) {
        var page = status == null
                ? bookingRepository.findAll(pageable)
                : bookingRepository.findByStatus(status, pageable);
        return PageResponse.from(page.map(this::toResponse));
    }

    /** Owner or ADMIN cancels a PENDING or CONFIRMED booking that has not started yet. */
    @Transactional
    public BookingResponse cancel(Long id, UserPrincipal principal) {
        Booking booking = findOrThrow(id);
        boolean isOwner = booking.getUser().getId().equals(principal.id());
        if (!isOwner && !isAdmin(principal)) {
            // 404 instead of 403: don't reveal that another user's booking with this id exists
            throw new NotFoundException("Booking not found with id: " + id);
        }
        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw new ConflictException("Booking is already cancelled");
        }
        if (!booking.getStartTime().isAfter(clock.instant())) {
            throw new BadRequestException("Cannot cancel a booking that has already started");
        }
        booking.setStatus(BookingStatus.CANCELLED);   // the slot becomes free again
        publish(BookingEvent.Type.CANCELLED, booking);
        return toResponse(booking);
    }

    /** ADMIN: PENDING -> CONFIRMED. */
    @Transactional
    public BookingResponse confirm(Long id) {
        return changePendingStatus(id, BookingStatus.CONFIRMED, BookingEvent.Type.CONFIRMED);
    }

    /** ADMIN: PENDING -> CANCELLED. */
    @Transactional
    public BookingResponse reject(Long id) {
        return changePendingStatus(id, BookingStatus.CANCELLED, BookingEvent.Type.REJECTED);
    }

    /**
     * Cancels PENDING bookings that nobody confirmed within {@code app.booking.pending-timeout},
     * so an unconfirmed hold does not block the slot forever. Called by BookingExpiryJob.
     *
     * @return how many bookings were cancelled
     */
    @Transactional
    public int expireStalePending() {
        Instant cutoff = clock.instant().minus(props.pendingTimeout());
        return bookingRepository.cancelPendingCreatedBefore(cutoff);
    }

    /** One-hour slots of a court on a given day, each AVAILABLE, BOOKED or PAST (public). */
    @Transactional(readOnly = true)
    public AvailabilityResponse availability(Long courtId, LocalDate date) {
        Court court = courtRepository.findByIdAndActiveTrue(courtId)
                .orElseThrow(() -> new NotFoundException("Court not found with id: " + courtId));

        Instant dayStart = date.atStartOfDay(props.zone()).toInstant();
        Instant dayEnd = date.plusDays(1).atStartOfDay(props.zone()).toInstant();
        List<Booking> booked = bookingRepository.findOverlapping(courtId, dayStart, dayEnd, BookingStatus.CANCELLED);
        Instant now = clock.instant();

        List<Slot> slots = new ArrayList<>();
        // Slots run hour by hour from opening time while they still end before closing time.
        // "hour < 23" stops at 23:00, whose slot would end at 00:00 of the next day.
        for (LocalTime slotStart = firstWholeHourAtOrAfter(court.getOpenTime());
             slotStart != null && slotStart.getHour() < 23
                     && !slotStart.plusHours(1).isAfter(court.getCloseTime());
             slotStart = slotStart.plusHours(1)) {
            LocalTime slotEnd = slotStart.plusHours(1);
            Instant from = date.atTime(slotStart).atZone(props.zone()).toInstant();
            Instant to = date.atTime(slotEnd).atZone(props.zone()).toInstant();

            SlotStatus status;
            if (!from.isAfter(now)) {
                status = SlotStatus.PAST;
            } else if (booked.stream().anyMatch(b -> b.getStartTime().isBefore(to) && b.getEndTime().isAfter(from))) {
                status = SlotStatus.BOOKED;
            } else {
                status = SlotStatus.AVAILABLE;
            }
            slots.add(new Slot(slotStart, slotEnd, status));
        }
        return new AvailabilityResponse(courtId, date, court.getOpenTime(), court.getCloseTime(), slots);
    }

    private BookingResponse changePendingStatus(Long id, BookingStatus newStatus, BookingEvent.Type eventType) {
        Booking booking = findOrThrow(id);
        if (booking.getStatus() != BookingStatus.PENDING) {
            throw new ConflictException("Only PENDING bookings can be changed, this one is " + booking.getStatus());
        }
        booking.setStatus(newStatus);
        publish(eventType, booking);
        return toResponse(booking);
    }

    /** Copies plain values out of the entities now, while the transaction is still open. */
    private void publish(BookingEvent.Type type, Booking b) {
        events.publishEvent(new BookingEvent(
                type,
                b.getId(),
                b.getUser().getEmail(),
                b.getUser().getFullName(),
                b.getCourt().getName(),
                b.getStartTime().atZone(props.zone()).toOffsetDateTime(),
                b.getEndTime().atZone(props.zone()).toOffsetDateTime(),
                b.getTotalPrice()));
    }

    private Booking findOrThrow(Long id) {
        return bookingRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Booking not found with id: " + id));
    }

    private BookingResponse toResponse(Booking booking) {
        return BookingResponse.from(booking, props.zone());
    }

    private static boolean isAdmin(UserPrincipal principal) {
        return "ADMIN".equals(principal.role());
    }

    private static boolean isWholeHour(LocalTime t) {
        return t.getMinute() == 0 && t.getSecond() == 0 && t.getNano() == 0;
    }

    /** 06:00 -> 06:00, 06:30 -> 07:00, 23:30 -> null (no whole hour left that day). */
    private static LocalTime firstWholeHourAtOrAfter(LocalTime t) {
        if (isWholeHour(t)) {
            return t;
        }
        return t.getHour() == 23 ? null : LocalTime.of(t.getHour() + 1, 0);
    }
}

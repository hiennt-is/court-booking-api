package com.example.courtbooking.booking;

import com.example.courtbooking.booking.dto.AvailabilityResponse;
import com.example.courtbooking.booking.dto.AvailabilityResponse.SlotStatus;
import com.example.courtbooking.booking.dto.BookingResponse;
import com.example.courtbooking.booking.dto.CreateBookingRequest;
import com.example.courtbooking.common.exception.BadRequestException;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.common.exception.NotFoundException;
import com.example.courtbooking.court.Court;
import com.example.courtbooking.court.CourtRepository;
import com.example.courtbooking.court.CourtType;
import com.example.courtbooking.security.UserPrincipal;
import com.example.courtbooking.user.Role;
import com.example.courtbooking.user.User;
import com.example.courtbooking.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests: BookingService alone, with every dependency replaced by a Mockito mock.
 * No Spring, no database, so each test runs in milliseconds.
 *
 * Time is frozen at 2026-12-01 09:30 in Vietnam (02:30 UTC), so "past" and "future" are exact.
 */
@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = Instant.parse("2026-12-01T02:30:00Z");   // 09:30 in Vietnam
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate TOMORROW = TODAY.plusDays(1);

    @Mock BookingRepository bookingRepository;
    @Mock CourtRepository courtRepository;
    @Mock UserRepository userRepository;
    @Mock ApplicationEventPublisher events;

    BookingService service;
    Court court;
    User alice;
    UserPrincipal alicePrincipal;

    @BeforeEach
    void setUp() {
        service = new BookingService(bookingRepository, courtRepository, userRepository,
                new BookingProperties(VN, 4, 30, Duration.ofMinutes(15)), Clock.fixed(NOW, ZoneOffset.UTC), events);
        court = Court.builder()
                .id(1L).name("Court A").type(CourtType.BADMINTON)
                .pricePerHour(new BigDecimal("100000"))
                .openTime(LocalTime.of(6, 0)).closeTime(LocalTime.of(22, 0))
                .build();
        alice = User.builder().id(10L).email("alice@test.com").role(Role.USER).build();
        alicePrincipal = UserPrincipal.from(alice);
    }

    private static CreateBookingRequest request(LocalDate date, int startHour, int endHour) {
        return new CreateBookingRequest(1L, date, LocalTime.of(startHour, 0), LocalTime.of(endHour, 0));
    }

    private void courtIsLockable() {
        when(courtRepository.findActiveByIdForUpdate(1L)).thenReturn(Optional.of(court));
    }

    @Nested
    class Create {

        @Test
        void savesPendingBookingWithPriceAndUtcTimes() {
            courtIsLockable();
            when(bookingRepository.existsOverlapping(eq(1L), any(), any(), eq(BookingStatus.CANCELLED)))
                    .thenReturn(false);
            when(userRepository.getReferenceById(10L)).thenReturn(alice);
            when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

            BookingResponse res = service.create(request(TOMORROW, 8, 10), alicePrincipal);

            ArgumentCaptor<Booking> saved = ArgumentCaptor.forClass(Booking.class);
            verify(bookingRepository).save(saved.capture());
            Booking b = saved.getValue();
            assertThat(b.getStatus()).isEqualTo(BookingStatus.PENDING);
            assertThat(b.getTotalPrice()).isEqualByComparingTo("200000");          // 2 hours x 100,000
            assertThat(b.getStartTime()).isEqualTo(Instant.parse("2026-12-02T01:00:00Z")); // 08:00 VN = 01:00 UTC
            assertThat(b.getEndTime()).isEqualTo(Instant.parse("2026-12-02T03:00:00Z"));
            assertThat(res.startTime().toString()).isEqualTo("2026-12-02T08:00+07:00");
        }

        @Test
        void usesTheLockingQuery() {
            courtIsLockable();
            when(bookingRepository.existsOverlapping(anyLong(), any(), any(), any())).thenReturn(true);

            assertThatThrownBy(() -> service.create(request(TOMORROW, 8, 9), alicePrincipal))
                    .isInstanceOf(ConflictException.class);

            // The non-locking lookup must never be used for creating bookings
            verify(courtRepository, never()).findByIdAndActiveTrue(anyLong());
        }

        @Test
        void overlappingSlotIsRejectedWith409AndNothingIsSaved() {
            courtIsLockable();
            when(bookingRepository.existsOverlapping(anyLong(), any(), any(), any())).thenReturn(true);

            assertThatThrownBy(() -> service.create(request(TOMORROW, 8, 10), alicePrincipal))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("This time slot is already booked");
            verify(bookingRepository, never()).save(any());
            verify(events, never()).publishEvent(any(Object.class));   // no "booking received" email
        }

        @Test
        void publishesCreatedEventWithPlainValuesForTheEmail() {
            courtIsLockable();
            when(bookingRepository.existsOverlapping(anyLong(), any(), any(), any())).thenReturn(false);
            when(userRepository.getReferenceById(10L)).thenReturn(alice);
            when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

            service.create(request(TOMORROW, 8, 10), alicePrincipal);

            ArgumentCaptor<BookingEvent> event = ArgumentCaptor.forClass(BookingEvent.class);
            verify(events).publishEvent(event.capture());
            assertThat(event.getValue().type()).isEqualTo(BookingEvent.Type.CREATED);
            assertThat(event.getValue().userEmail()).isEqualTo("alice@test.com");
            assertThat(event.getValue().courtName()).isEqualTo("Court A");
            assertThat(event.getValue().startTime().toString()).isEqualTo("2026-12-02T08:00+07:00");
        }

        @Test
        void unknownCourtIs404() {
            when(courtRepository.findActiveByIdForUpdate(1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.create(request(TOMORROW, 8, 9), alicePrincipal))
                    .isInstanceOf(NotFoundException.class);
        }

        @Test
        void timesMustBeOnTheHour() {
            courtIsLockable();
            var req = new CreateBookingRequest(1L, TOMORROW, LocalTime.of(8, 30), LocalTime.of(9, 30));

            assertThatThrownBy(() -> service.create(req, alicePrincipal))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("on the hour");
        }

        @Test
        void mustBeInsideOpeningHours() {
            courtIsLockable();

            assertThatThrownBy(() -> service.create(request(TOMORROW, 5, 7), alicePrincipal))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("06:00 to 22:00");
            assertThatThrownBy(() -> service.create(request(TOMORROW, 21, 23), alicePrincipal))
                    .isInstanceOf(BadRequestException.class);
        }

        @Test
        void longerThanMaxHoursIsRejected() {
            courtIsLockable();

            assertThatThrownBy(() -> service.create(request(TOMORROW, 8, 13), alicePrincipal))   // 5 hours
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("at most 4 hours");
        }

        @Test
        void exactlyMaxHoursIsAllowed() {
            courtIsLockable();
            when(bookingRepository.existsOverlapping(anyLong(), any(), any(), any())).thenReturn(false);
            when(userRepository.getReferenceById(10L)).thenReturn(alice);
            when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

            BookingResponse res = service.create(request(TOMORROW, 8, 12), alicePrincipal);   // 4 hours

            assertThat(res.totalPrice()).isEqualByComparingTo("400000");
        }

        @Test
        void slotThatAlreadyStartedTodayIsInThePast() {
            courtIsLockable();
            // Now is 09:30, so 09:00-10:00 has already started
            assertThatThrownBy(() -> service.create(request(TODAY, 9, 10), alicePrincipal))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessage("Cannot book a time in the past");
        }

        @Test
        void laterTodayIsAllowed() {
            courtIsLockable();
            when(bookingRepository.existsOverlapping(anyLong(), any(), any(), any())).thenReturn(false);
            when(userRepository.getReferenceById(10L)).thenReturn(alice);
            when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

            assertThat(service.create(request(TODAY, 10, 11), alicePrincipal).status())
                    .isEqualTo(BookingStatus.PENDING);
        }

        @Test
        void moreThan30DaysAheadIsRejected() {
            courtIsLockable();

            assertThatThrownBy(() -> service.create(request(TODAY.plusDays(31), 8, 9), alicePrincipal))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("30 days");
        }
    }

    @Nested
    class Cancel {

        private Booking aliceBooking(BookingStatus status, Instant start) {
            return Booking.builder()
                    .id(100L).user(alice).court(court)
                    .startTime(start).endTime(start.plusSeconds(3600))
                    .totalPrice(new BigDecimal("100000")).status(status)
                    .build();
        }

        private final Instant tomorrow8am = Instant.parse("2026-12-02T01:00:00Z");

        @Test
        void ownerCancelsAndSlotIsFreed() {
            Booking b = aliceBooking(BookingStatus.CONFIRMED, tomorrow8am);
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(b));

            assertThat(service.cancel(100L, alicePrincipal).status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(b.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        }

        @Test
        void otherUserGets404NotForbidden() {
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(aliceBooking(BookingStatus.PENDING, tomorrow8am)));
            var bob = new UserPrincipal(20L, "bob@test.com", "x", "USER");

            assertThatThrownBy(() -> service.cancel(100L, bob)).isInstanceOf(NotFoundException.class);
        }

        @Test
        void adminMayCancelSomeoneElsesBooking() {
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(aliceBooking(BookingStatus.PENDING, tomorrow8am)));
            var admin = new UserPrincipal(1L, "admin@test.com", "x", "ADMIN");

            assertThat(service.cancel(100L, admin).status()).isEqualTo(BookingStatus.CANCELLED);
        }

        @Test
        void alreadyCancelledIs409() {
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(aliceBooking(BookingStatus.CANCELLED, tomorrow8am)));

            assertThatThrownBy(() -> service.cancel(100L, alicePrincipal)).isInstanceOf(ConflictException.class);
        }

        @Test
        void bookingThatAlreadyStartedCannotBeCancelled() {
            Instant started = NOW.minusSeconds(600);
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(aliceBooking(BookingStatus.CONFIRMED, started)));

            assertThatThrownBy(() -> service.cancel(100L, alicePrincipal))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("already started");
        }
    }

    @Nested
    class AdminDecisions {

        private Booking pending() {
            return Booking.builder()
                    .id(100L).user(alice).court(court)
                    .startTime(Instant.parse("2026-12-02T01:00:00Z")).endTime(Instant.parse("2026-12-02T02:00:00Z"))
                    .totalPrice(new BigDecimal("100000")).status(BookingStatus.PENDING)
                    .build();
        }

        @Test
        void confirmMovesPendingToConfirmed() {
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(pending()));

            assertThat(service.confirm(100L).status()).isEqualTo(BookingStatus.CONFIRMED);
        }

        @Test
        void rejectMovesPendingToCancelledAndPublishesRejected() {
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(pending()));

            assertThat(service.reject(100L).status()).isEqualTo(BookingStatus.CANCELLED);

            ArgumentCaptor<BookingEvent> event = ArgumentCaptor.forClass(BookingEvent.class);
            verify(events).publishEvent(event.capture());
            assertThat(event.getValue().type()).isEqualTo(BookingEvent.Type.REJECTED);
        }

        @Test
        void expiryCancelsPendingOlderThan15Minutes() {
            when(bookingRepository.cancelPendingCreatedBefore(NOW.minus(Duration.ofMinutes(15)))).thenReturn(3);

            assertThat(service.expireStalePending()).isEqualTo(3);
        }

        @Test
        void confirmingANonPendingBookingIs409() {
            Booking b = pending();
            b.setStatus(BookingStatus.CONFIRMED);
            when(bookingRepository.findById(100L)).thenReturn(Optional.of(b));

            assertThatThrownBy(() -> service.confirm(100L))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("Only PENDING");
        }

        @Test
        void unknownBookingIs404() {
            when(bookingRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.confirm(999L)).isInstanceOf(NotFoundException.class);
        }
    }

    @Nested
    class Availability {

        @Test
        void marksPastBookedAndAvailableSlots() {
            court.setCloseTime(LocalTime.of(12, 0));   // 06:00-12:00 -> 6 slots
            when(courtRepository.findByIdAndActiveTrue(1L)).thenReturn(Optional.of(court));
            Booking tenToEleven = Booking.builder()
                    .startTime(Instant.parse("2026-12-01T03:00:00Z"))    // 10:00 VN
                    .endTime(Instant.parse("2026-12-01T04:00:00Z"))      // 11:00 VN
                    .status(BookingStatus.PENDING).build();
            when(bookingRepository.findOverlapping(eq(1L), any(), any(), eq(BookingStatus.CANCELLED)))
                    .thenReturn(List.of(tenToEleven));

            AvailabilityResponse res = service.availability(1L, TODAY);   // now is 09:30

            assertThat(res.slots()).extracting(s -> s.start().getHour() + ":" + s.status())
                    .containsExactly(
                            "6:" + SlotStatus.PAST,
                            "7:" + SlotStatus.PAST,
                            "8:" + SlotStatus.PAST,
                            "9:" + SlotStatus.PAST,       // started at 09:00, now 09:30
                            "10:" + SlotStatus.BOOKED,
                            "11:" + SlotStatus.AVAILABLE);
        }

        @Test
        void courtOpeningAtHalfPastStartsSlotsAtTheNextHour() {
            court.setOpenTime(LocalTime.of(6, 30));
            court.setCloseTime(LocalTime.of(9, 0));
            when(courtRepository.findByIdAndActiveTrue(1L)).thenReturn(Optional.of(court));
            when(bookingRepository.findOverlapping(anyLong(), any(), any(), any())).thenReturn(List.of());

            AvailabilityResponse res = service.availability(1L, TOMORROW);

            assertThat(res.slots()).extracting(s -> s.start().toString()).containsExactly("07:00", "08:00");
        }

        @Test
        void unknownCourtIs404() {
            when(courtRepository.findByIdAndActiveTrue(1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.availability(1L, TOMORROW)).isInstanceOf(NotFoundException.class);
        }
    }
}

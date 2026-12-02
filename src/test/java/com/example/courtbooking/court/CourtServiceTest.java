package com.example.courtbooking.court;

import com.example.courtbooking.booking.Booking;
import com.example.courtbooking.booking.BookingProperties;
import com.example.courtbooking.booking.BookingRepository;
import com.example.courtbooking.booking.BookingStatus;
import com.example.courtbooking.common.exception.BadRequestException;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.common.exception.NotFoundException;
import com.example.courtbooking.court.dto.CourtRequest;
import com.example.courtbooking.court.dto.CourtResponse;
import com.example.courtbooking.storage.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CourtServiceTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = Instant.parse("2026-12-01T02:30:00Z");   // 09:30 in Vietnam

    @Mock CourtRepository courtRepository;
    @Mock StorageService storageService;
    @Mock BookingRepository bookingRepository;

    CourtService service;

    @BeforeEach
    void setUp() {
        service = new CourtService(courtRepository, storageService, bookingRepository,
                new BookingProperties(VN, 4, 30, Duration.ofMinutes(15)), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static Court court() {
        return Court.builder()
                .id(1L).name("Old name").type(CourtType.TENNIS)
                .pricePerHour(new BigDecimal("100000"))
                .openTime(LocalTime.of(6, 0)).closeTime(LocalTime.of(22, 0))
                .build();
    }

    private static CourtRequest request(String name, int openHour, int closeHour) {
        return new CourtRequest(name, CourtType.BADMINTON, new BigDecimal("150000"),
                LocalTime.of(openHour, 0), LocalTime.of(closeHour, 0));
    }

    /** A booking tomorrow from startHour to endHour, Vietnam time. */
    private static Booking bookingTomorrow(int startHour, int endHour) {
        Instant tomorrowMidnightVn = Instant.parse("2026-12-01T17:00:00Z");   // 2026-12-02 00:00 +07
        return Booking.builder()
                .startTime(tomorrowMidnightVn.plus(Duration.ofHours(startHour)))
                .endTime(tomorrowMidnightVn.plus(Duration.ofHours(endHour)))
                .status(BookingStatus.CONFIRMED)
                .build();
    }

    private void lockReturns(Court c) {
        when(courtRepository.findActiveByIdForUpdate(1L)).thenReturn(Optional.of(c));
    }

    private void unfinishedBookingsAre(Booking... bookings) {
        when(bookingRepository.findUnfinished(1L, NOW, BookingStatus.CANCELLED)).thenReturn(List.of(bookings));
    }

    @Test
    void createTrimsNameAndStartsActive() {
        when(courtRepository.save(any(Court.class))).thenAnswer(inv -> inv.getArgument(0));

        CourtResponse res = service.create(request("  Court A  ", 6, 22));

        ArgumentCaptor<Court> saved = ArgumentCaptor.forClass(Court.class);
        verify(courtRepository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Court A");
        assertThat(saved.getValue().isActive()).isTrue();
        assertThat(res.imageUrl()).isNull();
    }

    @Test
    void minPriceAboveMaxPriceIs400AndDoesNotQuery() {
        assertThatThrownBy(() -> service.list(null, new BigDecimal("200"), new BigDecimal("100"), Pageable.unpaged()))
                .isInstanceOf(BadRequestException.class);

        verify(courtRepository, never()).findAll(ArgumentMatchers.<Specification<Court>>any(), any(Pageable.class));
    }

    @Test
    void equalMinAndMaxPriceIsAllowedEvenWithDifferentScale() {
        // 100.0 vs 100.00: equals() says different, compareTo() says equal; must not throw
        when(courtRepository.findAll(ArgumentMatchers.<Specification<Court>>any(), any(Pageable.class)))
                .thenReturn(Page.empty());

        assertThat(service.list(null, new BigDecimal("100.0"), new BigDecimal("100.00"), Pageable.unpaged())
                .content()).isEmpty();
    }

    @Test
    void getByIdOfMissingOrInactiveCourtIs404() {
        when(courtRepository.findByIdAndActiveTrue(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(1L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void responseTurnsStoredImageKeyIntoUrl() {
        Court c = court();
        c.setImageUrl("courts/1/abc.png");
        when(courtRepository.findByIdAndActiveTrue(1L)).thenReturn(Optional.of(c));
        when(storageService.urlFor("courts/1/abc.png")).thenReturn("/uploads/courts/1/abc.png");

        assertThat(service.getById(1L).imageUrl()).isEqualTo("/uploads/courts/1/abc.png");
    }

    @Nested
    class Update {

        @Test
        void changesFieldsWithoutCallingSave() {
            Court c = court();
            lockReturns(c);
            unfinishedBookingsAre();

            service.update(1L, request(" New name ", 7, 21));

            assertThat(c.getName()).isEqualTo("New name");
            assertThat(c.getPricePerHour()).isEqualByComparingTo("150000");
            verify(courtRepository, never()).save(any());   // dirty checking does the UPDATE
        }

        @Test
        void usesTheSameCourtLockAsBookingCreation() {
            lockReturns(court());
            unfinishedBookingsAre();

            service.update(1L, request("A", 6, 22));

            verify(courtRepository, never()).findByIdAndActiveTrue(any());
        }

        @Test
        void hoursThatStillCoverEveryUpcomingBookingAreAllowed() {
            Court c = court();
            lockReturns(c);
            unfinishedBookingsAre(bookingTomorrow(8, 10));

            service.update(1L, request("A", 8, 10));   // exactly fits 08:00-10:00

            assertThat(c.getOpenTime()).isEqualTo(LocalTime.of(8, 0));
        }

        @Test
        void openingLaterThanAnUpcomingBookingIs409() {
            Court c = court();
            lockReturns(c);
            unfinishedBookingsAre(bookingTomorrow(7, 9));

            assertThatThrownBy(() -> service.update(1L, request("A", 8, 22)))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("1 upcoming booking(s) fall outside the new opening hours 08:00-22:00");
            assertThat(c.getOpenTime()).isEqualTo(LocalTime.of(6, 0));   // unchanged
        }

        @Test
        void closingBeforeAnUpcomingBookingEndsIs409() {
            lockReturns(court());
            unfinishedBookingsAre(bookingTomorrow(20, 22));

            assertThatThrownBy(() -> service.update(1L, request("A", 6, 21)))
                    .isInstanceOf(ConflictException.class);
        }
    }

    @Nested
    class Delete {

        @Test
        void courtWithoutUpcomingBookingsIsSoftDeleted() {
            Court c = court();
            lockReturns(c);
            unfinishedBookingsAre();

            service.delete(1L);

            assertThat(c.isActive()).isFalse();
            verify(courtRepository, never()).delete(any(Court.class));
        }

        @Test
        void courtWithUpcomingBookingsIs409AndStaysActive() {
            Court c = court();
            lockReturns(c);
            unfinishedBookingsAre(bookingTomorrow(8, 9), bookingTomorrow(10, 11));

            assertThatThrownBy(() -> service.delete(1L))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Court has 2 upcoming booking(s); cancel them before deleting the court");
            assertThat(c.isActive()).isTrue();
        }

        @Test
        void missingCourtIs404() {
            when(courtRepository.findActiveByIdForUpdate(1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.delete(1L)).isInstanceOf(NotFoundException.class);
        }
    }
}

package com.example.courtbooking.booking;

import com.example.courtbooking.TestcontainersConfiguration;
import com.example.courtbooking.booking.dto.BookingResponse;
import com.example.courtbooking.booking.dto.CreateBookingRequest;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.court.Court;
import com.example.courtbooking.court.CourtRepository;
import com.example.courtbooking.court.CourtType;
import com.example.courtbooking.security.UserPrincipal;
import com.example.courtbooking.user.Role;
import com.example.courtbooking.user.User;
import com.example.courtbooking.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * What happens AROUND a booking, against a real PostgreSQL:
 * the confirmation email (async, after commit) and the auto-cancel of stale PENDING bookings.
 * The mail sender is replaced by a Mockito mock so we can see exactly what would be sent.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BookingSideEffectsIntegrationTest {

    @MockitoBean JavaMailSender mailSender;

    @Autowired BookingService bookingService;
    @Autowired BookingRepository bookingRepository;
    @Autowired CourtRepository courtRepository;
    @Autowired UserRepository userRepository;
    @Autowired BookingProperties props;
    @Autowired JdbcTemplate jdbc;

    Court court;
    UserPrincipal alice;
    LocalDate date;

    @BeforeEach
    void setUp() {
        court = courtRepository.save(Court.builder()
                .name("Side effects " + UUID.randomUUID()).type(CourtType.TENNIS)
                .pricePerHour(new BigDecimal("100000"))
                .openTime(LocalTime.of(6, 0)).closeTime(LocalTime.of(22, 0))
                .build());
        alice = UserPrincipal.from(userRepository.save(User.builder()
                .email("alice-" + UUID.randomUUID() + "@test.com").passwordHash("x")
                .fullName("Alice").role(Role.USER).build()));
        date = LocalDate.now(props.zone()).plusDays(2);
        clearInvocations(mailSender);
    }

    private CreateBookingRequest slot(int start, int end) {
        return new CreateBookingRequest(court.getId(), date, LocalTime.of(start, 0), LocalTime.of(end, 0));
    }

    @Test
    void emailIsSentAfterCommitOnABackgroundThread() {
        AtomicReference<String> senderThread = new AtomicReference<>();
        doAnswer(inv -> {
            senderThread.set(Thread.currentThread().getName());
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));

        BookingResponse booking = bookingService.create(slot(8, 9), alice);

        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, timeout(5000)).send(mail.capture());   // async: wait up to 5s for it
        assertThat(mail.getValue().getTo()).containsExactly(alice.email());
        assertThat(mail.getValue().getSubject()).isEqualTo("Booking received #" + booking.id() + " - " + court.getName());
        assertThat(senderThread.get())
                .as("email must not be sent on the HTTP/test thread")
                .startsWith("async-");
    }

    @Test
    void rejectedBookingSendsNoEmail() {
        bookingService.create(slot(10, 11), alice);
        verify(mailSender, timeout(5000)).send(any(SimpleMailMessage.class));
        clearInvocations(mailSender);

        assertThatThrownBy(() -> bookingService.create(slot(10, 11), alice))
                .isInstanceOf(ConflictException.class);

        // The transaction rolled back, so AFTER_COMMIT never fires: no misleading email
        verify(mailSender, after(1000).never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void stalePendingBookingIsAutoCancelledAndItsSlotFreed() {
        BookingResponse stale = bookingService.create(slot(14, 15), alice);
        BookingResponse fresh = bookingService.create(slot(16, 17), alice);
        // Pretend the first one was made 20 minutes ago (timeout is 15 minutes)
        jdbc.update("update bookings set created_at = now() - interval '20 minutes' where id = ?", stale.id());

        int cancelled = bookingService.expireStalePending();

        assertThat(cancelled).isGreaterThanOrEqualTo(1);
        assertThat(bookingRepository.findById(stale.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(bookingRepository.findById(fresh.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.PENDING);
        // The released slot can be booked again
        assertThat(bookingService.create(slot(14, 15), alice).status()).isEqualTo(BookingStatus.PENDING);
    }

    @Test
    void expiryBumpsVersionSoAConcurrentConfirmCannotOverwriteIt() {
        BookingResponse b = bookingService.create(slot(18, 19), alice);
        long versionBefore = bookingRepository.findById(b.id()).orElseThrow().getVersion();
        jdbc.update("update bookings set created_at = now() - interval '20 minutes' where id = ?", b.id());

        bookingService.expireStalePending();

        assertThat(bookingRepository.findById(b.id()).orElseThrow().getVersion()).isEqualTo(versionBefore + 1);
    }

    @Test
    void confirmedBookingsAreNeverExpired() {
        BookingResponse b = bookingService.create(slot(20, 21), alice);
        bookingService.confirm(b.id());
        jdbc.update("update bookings set created_at = now() - interval '20 minutes' where id = ?", b.id());

        bookingService.expireStalePending();

        assertThat(bookingRepository.findById(b.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(mailSender, never()).send(any(SimpleMailMessage[].class));
    }
}

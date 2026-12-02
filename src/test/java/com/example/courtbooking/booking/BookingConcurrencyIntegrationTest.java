package com.example.courtbooking.booking;

import com.example.courtbooking.TestcontainersConfiguration;
import com.example.courtbooking.booking.dto.CreateBookingRequest;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.court.Court;
import com.example.courtbooking.court.CourtRepository;
import com.example.courtbooking.court.CourtType;
import com.example.courtbooking.security.UserPrincipal;
import com.example.courtbooking.user.Role;
import com.example.courtbooking.user.User;
import com.example.courtbooking.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the core promise of the project against a REAL PostgreSQL:
 * when many people book the same slot at the same moment, exactly one succeeds.
 *
 * No @Transactional on the class on purpose: every thread must run its own real transaction
 * and commit, exactly like concurrent HTTP requests in production.
 * Each test uses its own new court, so tests don't interfere with each other.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BookingConcurrencyIntegrationTest {

    private static final int THREADS = 10;

    @Autowired BookingService bookingService;
    @Autowired BookingRepository bookingRepository;
    @Autowired CourtRepository courtRepository;
    @Autowired UserRepository userRepository;
    @Autowired BookingProperties props;

    @Test
    void tenUsersBookingTheSameSlotAtOnce_onlyOneSucceeds() throws Exception {
        Court court = newCourt();
        LocalDate date = LocalDate.now(props.zone()).plusDays(2);
        CreateBookingRequest sameSlot = new CreateBookingRequest(
                court.getId(), date, LocalTime.of(15, 0), LocalTime.of(16, 0));

        List<UserPrincipal> users = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            users.add(UserPrincipal.from(newUser()));
        }

        AtomicInteger success = new AtomicInteger();
        AtomicInteger conflict = new AtomicInteger();
        List<Throwable> unexpected = Collections.synchronizedList(new ArrayList<>());

        runAllAtOnce(users.stream().<Callable<Void>>map(user -> () -> {
            try {
                bookingService.create(sameSlot, user);
                success.incrementAndGet();
            } catch (ConflictException e) {
                conflict.incrementAndGet();
            } catch (Throwable t) {
                unexpected.add(t);   // e.g. a DB constraint error would mean the app-level lock failed
            }
            return null;
        }).toList());

        assertThat(unexpected).isEmpty();
        assertThat(success.get()).isEqualTo(1);
        assertThat(conflict.get()).isEqualTo(THREADS - 1);
        // And the database really holds exactly one active booking for that slot
        assertThat(activeBookingsOf(court, date)).hasSize(1);
    }

    @Test
    void bookingsOnDifferentCourtsDoNotBlockEachOther() throws Exception {
        LocalDate date = LocalDate.now(props.zone()).plusDays(2);
        UserPrincipal user = UserPrincipal.from(newUser());
        List<Court> courts = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            courts.add(newCourt());
        }
        AtomicInteger success = new AtomicInteger();

        runAllAtOnce(courts.stream().<Callable<Void>>map(c -> () -> {
            bookingService.create(new CreateBookingRequest(
                    c.getId(), date, LocalTime.of(15, 0), LocalTime.of(16, 0)), user);
            success.incrementAndGet();
            return null;
        }).toList());

        // The lock is per court, so the same hour on 5 different courts all succeed
        assertThat(success.get()).isEqualTo(5);
    }

    /**
     * Layer 2 on its own: write straight through the repository, skipping BookingService and its
     * lock and overlap check, as a buggy future code path might. PostgreSQL must still refuse.
     */
    @Test
    void databaseConstraintRejectsOverlapEvenWhenAppChecksAreBypassed() {
        Court court = newCourt();
        User user = newUser();
        Instant start = Instant.now().plusSeconds(86_400).truncatedTo(java.time.temporal.ChronoUnit.HOURS);

        bookingRepository.saveAndFlush(booking(court, user, start, start.plusSeconds(3600), BookingStatus.PENDING));

        // 30 minutes later, overlapping by half an hour -> rejected by bookings_no_overlap
        assertThatThrownBy(() -> bookingRepository.saveAndFlush(booking(court, user,
                start.plusSeconds(1800), start.plusSeconds(5400), BookingStatus.PENDING)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(e -> assertThat(((DataIntegrityViolationException) e).getMostSpecificCause().getMessage())
                        .contains("bookings_no_overlap"));

        // Adjacent slot is fine: '[)' range, so 1h-2h does not overlap 0h-1h
        bookingRepository.saveAndFlush(booking(court, user, start.plusSeconds(3600), start.plusSeconds(7200),
                BookingStatus.PENDING));
        // A CANCELLED booking does not count, so it may overlap
        bookingRepository.saveAndFlush(booking(court, user, start, start.plusSeconds(3600), BookingStatus.CANCELLED));
    }

    // ── helpers ──────────────────────────────────────────────────

    /** Starts all tasks, holds them at a starting line, then releases them at the same instant. */
    private static void runAllAtOnce(List<Callable<Void>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (Callable<Void> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();          // everybody waits here...
                    return task.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();              // ...and starts together
            for (Future<Void> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private List<Booking> activeBookingsOf(Court court, LocalDate date) {
        Instant from = date.atStartOfDay(props.zone()).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(props.zone()).toInstant();
        return bookingRepository.findOverlapping(court.getId(), from, to, BookingStatus.CANCELLED);
    }

    private Court newCourt() {
        return courtRepository.save(Court.builder()
                .name("Concurrency " + UUID.randomUUID())
                .type(CourtType.BADMINTON)
                .pricePerHour(new BigDecimal("100000"))
                .openTime(LocalTime.of(6, 0))
                .closeTime(LocalTime.of(22, 0))
                .build());
    }

    private User newUser() {
        return userRepository.save(User.builder()
                .email("user-" + UUID.randomUUID() + "@test.com")
                .passwordHash("not-used")
                .fullName("Test User")
                .role(Role.USER)
                .build());
    }

    private static Booking booking(Court court, User user, Instant start, Instant end, BookingStatus status) {
        return Booking.builder()
                .court(court)
                .user(user)
                .startTime(start)
                .endTime(end)
                .totalPrice(BigDecimal.ZERO)
                .status(status)
                .build();
    }
}

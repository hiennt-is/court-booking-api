package com.example.courtbooking.booking;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    // @EntityGraph loads court and user in the same query (JOIN). Without it, mapping a page
    // of 10 bookings to responses would fire 1 + 10 + 10 queries: the "N+1 problem".

    @EntityGraph(attributePaths = {"court", "user"})
    Page<Booking> findByUserId(Long userId, Pageable pageable);

    @EntityGraph(attributePaths = {"court", "user"})
    Page<Booking> findByStatus(BookingStatus status, Pageable pageable);

    @Override
    @EntityGraph(attributePaths = {"court", "user"})
    Page<Booking> findAll(Pageable pageable);

    /**
     * True if a non-cancelled booking on this court overlaps [start, end).
     * Two ranges overlap when each one starts before the other ends.
     */
    @Query("""
            select count(b) > 0 from Booking b
            where b.court.id = :courtId
              and b.status <> :ignored
              and b.startTime < :end
              and b.endTime > :start
            """)
    boolean existsOverlapping(Long courtId, Instant start, Instant end, BookingStatus ignored);

    /**
     * One UPDATE statement for all stale PENDING bookings, instead of loading them one by one.
     * A bulk update skips @Version handling, so the version is bumped by hand: an admin who
     * confirms one of these at the same moment then gets an optimistic-lock 409 instead of
     * silently overwriting the cancellation.
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            update Booking b
               set b.status = com.example.courtbooking.booking.BookingStatus.CANCELLED,
                   b.version = b.version + 1
             where b.status = com.example.courtbooking.booking.BookingStatus.PENDING
               and b.createdAt < :cutoff
            """)
    int cancelPendingCreatedBefore(Instant cutoff);

    /**
     * Non-cancelled bookings of a court that have not finished yet (end after {@code now}),
     * including one in progress. Used to stop deleting a court or shrinking its hours under them.
     */
    @Query("""
            select b from Booking b
            where b.court.id = :courtId
              and b.status <> :ignored
              and b.endTime > :now
            order by b.startTime
            """)
    List<Booking> findUnfinished(Long courtId, Instant now, BookingStatus ignored);

    /** Non-cancelled bookings on this court that overlap [from, to), e.g. one whole day. */
    @Query("""
            select b from Booking b
            where b.court.id = :courtId
              and b.status <> :ignored
              and b.startTime < :to
              and b.endTime > :from
            order by b.startTime
            """)
    List<Booking> findOverlapping(Long courtId, Instant from, Instant to, BookingStatus ignored);
}

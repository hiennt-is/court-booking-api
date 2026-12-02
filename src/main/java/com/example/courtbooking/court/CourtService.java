package com.example.courtbooking.court;

import com.example.courtbooking.booking.Booking;
import com.example.courtbooking.booking.BookingProperties;
import com.example.courtbooking.booking.BookingRepository;
import com.example.courtbooking.booking.BookingStatus;
import com.example.courtbooking.common.PageResponse;
import com.example.courtbooking.common.exception.BadRequestException;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.common.exception.NotFoundException;
import com.example.courtbooking.court.dto.CourtRequest;
import com.example.courtbooking.court.dto.CourtResponse;
import com.example.courtbooking.storage.ImageType;
import com.example.courtbooking.storage.StorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CourtService {
    private final CourtRepository courtRepository;
    private final StorageService storageService;
    private final BookingRepository bookingRepository;
    private final BookingProperties bookingProperties;
    private final Clock clock;

    @Transactional
    public CourtResponse create(CourtRequest req) {
        Court court = Court.builder()
                .name(req.name().trim())
                .type(req.type())
                .pricePerHour(req.pricePerHour())
                .openTime(req.openTime())
                .closeTime(req.closeTime())
                .build();

        return toResponse(courtRepository.save(court));
    }

    @Transactional(readOnly = true)
    public CourtResponse getById(Long id) {
        return toResponse(findActiveOrThrow(id));
    }

    @Transactional(readOnly = true)
    public PageResponse<CourtResponse> list(CourtType type, BigDecimal minPrice, BigDecimal maxPrice,
                                            Pageable pageable) {
        // BigDecimal must be compared with compareTo: equals() also compares scale (100.0 vs 100.00)
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new BadRequestException("minPrice must not be greater than maxPrice");
        }
        return PageResponse.from(courtRepository
                .findAll(CourtSpecifications.filter(type, minPrice, maxPrice), pageable)
                .map(this::toResponse));
    }

    /**
     * Name, type and price can always change (existing bookings keep the price they were made at).
     * New opening hours are refused with 409 if an upcoming booking would fall outside them.
     */
    @Transactional
    public CourtResponse update(Long id, CourtRequest req) {
        Court court = lockActiveOrThrow(id);

        List<Booking> outside = unfinishedBookings(id).stream()
                .filter(b -> isOutsideHours(b, req.openTime(), req.closeTime()))
                .toList();
        if (!outside.isEmpty()) {
            throw new ConflictException(outside.size() + " upcoming booking(s) fall outside the new opening hours "
                    + req.openTime() + "-" + req.closeTime() + "; cancel or move them first");
        }

        court.setName(req.name().trim());
        court.setType(req.type());
        court.setPricePerHour(req.pricePerHour());
        court.setOpenTime(req.openTime());
        court.setCloseTime(req.closeTime());

        return toResponse(court);
    }

    /** Soft delete. Refused with 409 while the court still has bookings that have not finished. */
    @Transactional
    public void delete(Long id) {
        Court court = lockActiveOrThrow(id);
        int upcoming = unfinishedBookings(id).size();
        if (upcoming > 0) {
            throw new ConflictException("Court has " + upcoming
                    + " upcoming booking(s); cancel them before deleting the court");
        }
        court.setActive(false);
    }

    /**
     * Replaces the court's image. The DB stores only the storage key (e.g. courts/3/uuid.png);
     * the public URL is built when the response is created.
     */
    @Transactional
    public CourtResponse uploadImage(Long id, MultipartFile file) {
        Court court = findActiveOrThrow(id);
        ImageType imageType = ImageType.detect(file);   // 400 if empty or not JPEG/PNG/WEBP

        // Server-generated name: never trust the client's file name (could be "../../x.sh")
        String key = "courts/" + id + "/" + UUID.randomUUID() + "." + imageType.extension();
        try (InputStream in = file.getInputStream()) {
            storageService.store(key, in, file.getSize(), imageType.contentType());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read uploaded file", e);
        }

        String oldKey = court.getImageUrl();
        court.setImageUrl(key);
        if (oldKey != null) {
            // Delete the old file only AFTER the DB commit succeeds. If we deleted it now and the
            // commit then failed, the DB would still point to a file that no longer exists.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    storageService.delete(oldKey);
                }
            });
        }
        return toResponse(court);
    }

    private CourtResponse toResponse(Court court) {
        String key = court.getImageUrl();
        return CourtResponse.from(court, key == null ? null : storageService.urlFor(key));
    }

    private Court findActiveOrThrow(Long id) {
        return courtRepository.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new NotFoundException("Court not found with id: " + id));
    }

    /**
     * Same SELECT ... FOR UPDATE lock that BookingService.create takes. While we check
     * "no upcoming bookings" and change the court, nobody can book it in between.
     */
    private Court lockActiveOrThrow(Long id) {
        return courtRepository.findActiveByIdForUpdate(id)
                .orElseThrow(() -> new NotFoundException("Court not found with id: " + id));
    }

    private List<Booking> unfinishedBookings(Long courtId) {
        return bookingRepository.findUnfinished(courtId, clock.instant(), BookingStatus.CANCELLED);
    }

    /** Compares in the courts' local time zone, the same zone opening hours are expressed in. */
    private boolean isOutsideHours(Booking b, LocalTime open, LocalTime close) {
        ZoneId zone = bookingProperties.zone();
        LocalTime start = b.getStartTime().atZone(zone).toLocalTime();
        LocalTime end = b.getEndTime().atZone(zone).toLocalTime();
        return start.isBefore(open) || end.isAfter(close);
    }
}

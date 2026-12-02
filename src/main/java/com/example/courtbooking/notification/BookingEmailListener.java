package com.example.courtbooking.notification;

import com.example.courtbooking.booking.BookingEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Reacts to booking events by sending an email.
 * <ul>
 *   <li>{@code AFTER_COMMIT}: runs only if the booking was really saved. A booking that is
 *       rolled back (e.g. 409 conflict) never sends a "booking received" email.</li>
 *   <li>{@code @Async}: runs on a background thread, so a slow or broken mail server does not
 *       slow down or fail the HTTP request.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class BookingEmailListener {

    private final EmailService emailService;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onBookingEvent(BookingEvent event) {
        emailService.sendBookingEmail(event);
    }
}

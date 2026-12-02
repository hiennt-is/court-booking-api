package com.example.courtbooking.notification;

import com.example.courtbooking.booking.BookingEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Builds and sends booking emails. Locally they land in Mailpit: http://localhost:8025 */
@Slf4j
@Service
public class EmailService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final JavaMailSender mailSender;
    private final String from;

    public EmailService(JavaMailSender mailSender, @Value("${app.mail.from}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    /**
     * Never throws: a failed email must not affect a booking that is already committed.
     * The failure is logged so it can be investigated (and alerted on in CloudWatch later).
     */
    public void sendBookingEmail(BookingEvent e) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(from);
        msg.setTo(e.userEmail());
        msg.setSubject(subject(e));
        msg.setText(body(e));
        try {
            mailSender.send(msg);
            log.info("Sent {} email for booking {} to {}", e.type(), e.bookingId(), e.userEmail());
        } catch (MailException ex) {
            log.warn("Could not send {} email for booking {}: {}", e.type(), e.bookingId(), ex.getMessage());
        }
    }

    static String subject(BookingEvent e) {
        String what = switch (e.type()) {
            case CREATED -> "Booking received";
            case CONFIRMED -> "Booking confirmed";
            case REJECTED -> "Booking rejected";
            case CANCELLED -> "Booking cancelled";
        };
        return what + " #" + e.bookingId() + " - " + e.courtName();
    }

    static String body(BookingEvent e) {
        String status = switch (e.type()) {
            case CREATED -> "We have received your booking. It is waiting for confirmation.";
            case CONFIRMED -> "Your booking is confirmed. See you on the court!";
            case REJECTED -> "Sorry, your booking could not be accepted. The slot has been released.";
            case CANCELLED -> "Your booking has been cancelled. The slot has been released.";
        };
        String price = NumberFormat.getIntegerInstance(Locale.of("vi", "VN")).format(e.totalPrice()) + " VND";
        return """
                Hi %s,

                %s

                Booking #%d
                Court:  %s
                Date:   %s
                Time:   %s - %s
                Price:  %s

                Court Booking
                """.formatted(
                e.userFullName(), status, e.bookingId(), e.courtName(),
                e.startTime().format(DATE), e.startTime().format(TIME), e.endTime().format(TIME), price);
    }
}

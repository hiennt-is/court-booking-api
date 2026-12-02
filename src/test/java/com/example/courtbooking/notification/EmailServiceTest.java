package com.example.courtbooking.notification;

import com.example.courtbooking.booking.BookingEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class EmailServiceTest {

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final EmailService emailService = new EmailService(mailSender, "no-reply@courtbooking.local");

    private static BookingEvent event(BookingEvent.Type type) {
        return new BookingEvent(type, 42L, "alice@test.com", "Alice", "Court A",
                OffsetDateTime.parse("2026-12-05T08:00:00+07:00"),
                OffsetDateTime.parse("2026-12-05T10:00:00+07:00"),
                new BigDecimal("200000.00"));
    }

    @Test
    void buildsReadableConfirmationEmail() {
        emailService.sendBookingEmail(event(BookingEvent.Type.CONFIRMED));

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(sent.capture());
        SimpleMailMessage msg = sent.getValue();
        assertThat(msg.getTo()).containsExactly("alice@test.com");
        assertThat(msg.getFrom()).isEqualTo("no-reply@courtbooking.local");
        assertThat(msg.getSubject()).isEqualTo("Booking confirmed #42 - Court A");
        assertThat(msg.getText())
                .contains("Hi Alice")
                .contains("05/12/2026")
                .contains("08:00 - 10:00")
                .contains("200.000 VND");   // Vietnamese thousands separator
    }

    @Test
    void eachEventTypeHasItsOwnSubject() {
        assertThat(EmailService.subject(event(BookingEvent.Type.CREATED))).startsWith("Booking received");
        assertThat(EmailService.subject(event(BookingEvent.Type.REJECTED))).startsWith("Booking rejected");
        assertThat(EmailService.subject(event(BookingEvent.Type.CANCELLED))).startsWith("Booking cancelled");
    }

    @Test
    void mailServerFailureIsSwallowedAndLogged() {
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        // The booking is already committed; a broken mail server must not turn into an error
        assertThatCode(() -> emailService.sendBookingEmail(event(BookingEvent.Type.CREATED)))
                .doesNotThrowAnyException();
    }
}

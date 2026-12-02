package com.example.courtbooking;

import com.example.courtbooking.booking.BookingProperties;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Whole-stack test through HTTP: JWT filter, @PreAuthorize, validation, JSON, error handler
 * and a real PostgreSQL. This is the manual Swagger walkthrough, automated.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BookingApiIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired BookingProperties props;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())   // run the real Spring Security filter chain
                .build();
    }

    @Test
    void fullBookingStory() throws Exception {
        String admin = login("admin@courtbooking.local", "Admin@123");
        String alice = register();
        String bob = register();
        String date = LocalDate.now(props.zone()).plusDays(3).toString();

        // Security: anonymous can browse but not create; a USER cannot create courts
        mvc.perform(get("/api/courts")).andExpect(status().isOk());
        postJson("/api/courts", null, courtJson()).andExpect(status().isUnauthorized());
        postJson("/api/courts", alice, courtJson()).andExpect(status().isForbidden());

        // ADMIN creates a court
        String courtBody = postJson("/api/courts", admin, courtJson())
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int courtId = JsonPath.read(courtBody, "$.id");

        // Alice books 08:00-10:00
        String booking = bookingJson(courtId, date, "08:00", "10:00");
        String aliceBooking = postJson("/api/bookings", alice, booking)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("PENDING")))
                .andExpect(jsonPath("$.totalPrice", is(200000.0)))
                .andReturn().getResponse().getContentAsString();
        int bookingId = JsonPath.read(aliceBooking, "$.id");

        // Bob tries the same slot -> 409 with the uniform error body
        postJson("/api/bookings", bob, booking)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", is("This time slot is already booked")))
                .andExpect(jsonPath("$.path", is("/api/bookings")));

        // The availability endpoint (public) shows the slot as BOOKED
        mvc.perform(get("/api/courts/{id}/availability", courtId).param("date", date))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots[?(@.start == '08:00:00')].status").value("BOOKED"))
                .andExpect(jsonPath("$.slots[?(@.start == '10:00:00')].status").value("AVAILABLE"));

        // Bob cannot cancel Alice's booking (404 so its existence is not revealed)
        postJson("/api/bookings/" + bookingId + "/cancel", bob, "")
                .andExpect(status().isNotFound());

        // Alice cancels -> the slot is free again and Bob gets it
        postJson("/api/bookings/" + bookingId + "/cancel", alice, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")));
        postJson("/api/bookings", bob, booking)
                .andExpect(status().isCreated());

        // Bob sees exactly his booking in /me
        mvc.perform(get("/api/bookings/me").header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].courtId", is(courtId)));
    }

    @Test
    void validationErrorsComeBackAs400WithFieldErrors() throws Exception {
        String alice = register();

        postJson("/api/bookings", alice, "{\"courtId\":1,\"date\":\"2026-12-05\",\"startTime\":\"10:00\",\"endTime\":\"09:00\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.startBeforeEnd").exists());

        postJson("/api/bookings", alice, "{\"date\":\"2026-12-05\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.courtId").exists())
                .andExpect(jsonPath("$.fieldErrors.startTime").exists());
    }

    @Test
    void logoutWorksWithoutAccessTokenAndRevokesTheRefreshToken() throws Exception {
        String email = "logout-" + UUID.randomUUID() + "@test.com";
        String res = postJson("/api/auth/register", null,
                "{\"email\":\"" + email + "\",\"password\":\"secret123\",\"fullName\":\"Test\"}")
                .andReturn().getResponse().getContentAsString();
        String refresh = JsonPath.read(res, "$.refreshToken");
        String body = "{\"refreshToken\":\"" + refresh + "\"}";

        // No Authorization header: as when the 15-minute access token has already expired
        postJson("/api/auth/logout", null, body).andExpect(status().isNoContent());
        postJson("/api/auth/refresh", null, body).andExpect(status().isUnauthorized());
    }

    @Test
    void courtWithUpcomingBookingCannotBeDeletedOrHaveItsHoursShrunk() throws Exception {
        String admin = login("admin@courtbooking.local", "Admin@123");
        String alice = register();
        String date = LocalDate.now(props.zone()).plusDays(4).toString();
        int courtId = JsonPath.read(postJson("/api/courts", admin, courtJson())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String booked = postJson("/api/bookings", alice, bookingJson(courtId, date, "07:00", "08:00"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int bookingId = JsonPath.read(booked, "$.id");

        // Delete -> 409, court still visible
        mvc.perform(delete("/api/courts/{id}", courtId).header("Authorization", "Bearer " + admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", is(
                        "Court has 1 upcoming booking(s); cancel them before deleting the court")));
        mvc.perform(get("/api/courts/{id}", courtId)).andExpect(status().isOk());

        // Opening at 08:00 would strand the 07:00 booking -> 409; a price change alone is fine
        putJson("/api/courts/" + courtId, admin, courtJson().replace("\"06:00\"", "\"08:00\""))
                .andExpect(status().isConflict());
        putJson("/api/courts/" + courtId, admin, courtJson().replace("100000", "120000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pricePerHour", is(120000)));

        // Once the booking is cancelled the court can be deleted
        postJson("/api/bookings/" + bookingId + "/cancel", alice, "").andExpect(status().isOk());
        mvc.perform(delete("/api/courts/{id}", courtId).header("Authorization", "Bearer " + admin))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/courts/{id}", courtId)).andExpect(status().isNotFound());
    }

    @Test
    void fiveWrongPasswordsLockOnlyTheAttackersMachine() throws Exception {
        String email = "brute-" + UUID.randomUUID() + "@test.com";
        postJson("/api/auth/register", null,
                "{\"email\":\"" + email + "\",\"password\":\"secret123\",\"fullName\":\"Test\"}")
                .andExpect(status().isCreated());
        String wrong = "{\"email\":\"" + email + "\",\"password\":\"wrong-pass\"}";
        String right = "{\"email\":\"" + email + "\",\"password\":\"secret123\"}";

        for (int i = 0; i < 5; i++) {
            postJson("/api/auth/login", null, wrong).andExpect(status().isUnauthorized());
        }

        // Locked on this machine: even the CORRECT password is refused, otherwise guessing could continue
        postJson("/api/auth/login", null, right)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "900"))
                .andExpect(jsonPath("$.message", is("Too many failed login attempts. Try again in 15 minute(s)")));

        // The real owner on another network is NOT locked out by the attacker
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(right)
                        .with(request -> {
                            request.setRemoteAddr("198.51.100.23");
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").exists());
    }

    // ── helpers ──────────────────────────────────────────────────

    private ResultActions putJson(String url, String token, String body) throws Exception {
        return mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(req);
    }

    private String login(String email, String password) throws Exception {
        String res = postJson("/api/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(res, "$.accessToken");
    }

    private String register() throws Exception {
        String email = "user-" + UUID.randomUUID() + "@test.com";
        String res = postJson("/api/auth/register", null,
                "{\"email\":\"" + email + "\",\"password\":\"secret123\",\"fullName\":\"Test\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(res, "$.accessToken");
    }

    private static String courtJson() {
        return "{\"name\":\"API Court\",\"type\":\"BADMINTON\",\"pricePerHour\":100000,"
                + "\"openTime\":\"06:00\",\"closeTime\":\"22:00\"}";
    }

    private static String bookingJson(int courtId, String date, String start, String end) {
        return "{\"courtId\":" + courtId + ",\"date\":\"" + date + "\",\"startTime\":\"" + start
                + "\",\"endTime\":\"" + end + "\"}";
    }
}

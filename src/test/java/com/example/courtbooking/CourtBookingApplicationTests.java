package com.example.courtbooking;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Starts the whole app (Flyway, Hibernate validation, security...) against a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class CourtBookingApplicationTests {

    @Test
    void contextLoads() {
    }
}

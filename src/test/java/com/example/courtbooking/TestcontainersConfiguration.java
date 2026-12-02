package com.example.courtbooking;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Starts a throw-away PostgreSQL 17 in Docker for integration tests.
 * {@code @ServiceConnection} makes Spring Boot point the DataSource at it automatically,
 * so tests no longer need {@code docker compose up}. Same engine as production, so the
 * exclusion constraint and tstzrange are tested for real (H2 has neither).
 *
 * Import it with {@code @Import(TestcontainersConfiguration.class)}. Test classes with the
 * same configuration share one Spring context, and therefore one container.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:17-alpine");
    }
}

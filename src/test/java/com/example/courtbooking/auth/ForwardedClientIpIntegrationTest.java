package com.example.courtbooking.auth;

import com.example.courtbooking.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Behind Nginx, every request reaches the app from Nginx's address. The login limits per IP only
 * work if Spring takes the client IP from X-Forwarded-For, which is what the prod setting
 * server.request.header.forwarded.strategy=web-server does (Tomcat's RemoteIpValve).
 *
 * This runs a REAL Tomcat on a random port (MockMvc would skip Tomcat valves). The test client
 * connects from 127.0.0.1, which Tomcat treats as a trusted internal proxy, like Nginx in the
 * Docker network. A wrong or deprecated property name would make this test fail.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.request.header.forwarded.strategy=web-server")
@Import(TestcontainersConfiguration.class)
class ForwardedClientIpIntegrationTest {

    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private int login(String email, String clientIp) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", clientIp)   // what Nginx adds
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"" + email + "\",\"password\":\"wrong-password\"}"))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void loginLimitsUseTheForwardedClientIpNotTheProxyIp() throws Exception {
        String email = "fwd-" + UUID.randomUUID() + "@test.com";

        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "203.0.113.10")).isEqualTo(401);
        }

        // Client 203.0.113.10 is now locked for this email...
        assertThat(login(email, "203.0.113.10")).isEqualTo(429);
        // ...but a different client behind the same proxy is not. If Spring ignored the header,
        // both would count as 127.0.0.1 and this would also be 429.
        assertThat(login(email, "198.51.100.20")).isEqualTo(401);
    }
}

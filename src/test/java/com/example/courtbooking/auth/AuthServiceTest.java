package com.example.courtbooking.auth;

import com.example.courtbooking.auth.dto.AuthResponse;
import com.example.courtbooking.auth.dto.LoginRequest;
import com.example.courtbooking.auth.dto.RegisterRequest;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.common.exception.InvalidTokenException;
import com.example.courtbooking.common.exception.TooManyRequestsException;
import com.example.courtbooking.security.JwtProperties;
import com.example.courtbooking.security.JwtService;
import com.example.courtbooking.security.UserPrincipal;
import com.example.courtbooking.user.Role;
import com.example.courtbooking.user.User;
import com.example.courtbooking.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    @Mock UserRepository userRepository;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock AuthenticationManager authenticationManager;
    @Mock JwtService jwtService;
    @Mock LoginAttemptService loginAttempts;

    AuthService service;

    @BeforeEach
    void setUp() {
        var props = new JwtProperties("unused-by-mocked-jwt-service", Duration.ofMinutes(15), Duration.ofDays(7));
        service = new AuthService(userRepository, refreshTokenRepository, passwordEncoder,
                authenticationManager, jwtService, props, Clock.fixed(NOW, ZoneOffset.UTC), loginAttempts);
    }

    private static User user() {
        return User.builder().id(1L).email("an@test.com").passwordHash("h").fullName("An").role(Role.USER).build();
    }

    @Test
    void registerRejectsExistingEmailIgnoringCase() {
        when(userRepository.existsByEmail("an@test.com")).thenReturn(true);

        assertThatThrownBy(() -> service.register(new RegisterRequest("An@Test.com", "secret123", "An")))
                .isInstanceOf(ConflictException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void registerAlwaysCreatesUserRoleAndHashesPassword() {
        when(userRepository.existsByEmail("an@test.com")).thenReturn(false);
        when(passwordEncoder.encode("secret123")).thenReturn("bcrypt-hash");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(jwtService.generateAccessToken(any())).thenReturn("access");

        AuthResponse res = service.register(new RegisterRequest(" An@Test.com ", "secret123", "An"));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(Role.USER);
        assertThat(saved.getValue().getEmail()).isEqualTo("an@test.com");
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("bcrypt-hash");
        assertThat(res.accessToken()).isEqualTo("access");
        assertThat(res.refreshToken()).isNotBlank();
    }

    @Test
    void refreshTokenIsStoredOnlyAsHash() {
        when(userRepository.existsByEmail(any())).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse res = service.register(new RegisterRequest("an@test.com", "secret123", "An"));

        ArgumentCaptor<RefreshToken> stored = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(stored.capture());
        assertThat(stored.getValue().getTokenHash())
                .isEqualTo(AuthService.hash(res.refreshToken()))
                .isNotEqualTo(res.refreshToken());
        assertThat(stored.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
    }

    @Test
    void wrongPasswordIsRecordedAsFailureAndStill401() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> service.login(new LoginRequest(" An@Test.com ", "wrong"), "203.0.113.7"))
                .isInstanceOf(BadCredentialsException.class);
        verify(loginAttempts).recordFailure("an@test.com", "203.0.113.7");
        verify(loginAttempts, never()).recordSuccess(any(), any());
    }

    @Test
    void lockedAccountIsRejectedBeforeCheckingThePassword() {
        doThrow(new TooManyRequestsException("locked", 900))
                .when(loginAttempts).checkAllowed("an@test.com", "203.0.113.7");

        assertThatThrownBy(() -> service.login(new LoginRequest("an@test.com", "correct"), "203.0.113.7"))
                .isInstanceOf(TooManyRequestsException.class);
        // The password is not even checked, so guessing during the lock reveals nothing
        verify(authenticationManager, never()).authenticate(any());
    }

    @Test
    void successfulLoginClearsTheFailureCounter() {
        User u = user();
        when(authenticationManager.authenticate(any())).thenReturn(
                new UsernamePasswordAuthenticationToken(UserPrincipal.from(u), null, List.of()));
        when(userRepository.getReferenceById(1L)).thenReturn(u);

        service.login(new LoginRequest("an@test.com", "secret123"), "203.0.113.7");

        verify(loginAttempts).recordSuccess("an@test.com", "203.0.113.7");
    }

    @Test
    void refreshWithUnknownTokenIs401() {
        when(refreshTokenRepository.findByTokenHash(AuthService.hash("nope"))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("nope")).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void refreshRotatesTheToken() {
        String hash = AuthService.hash("old");
        RefreshToken stored = RefreshToken.builder().user(user()).tokenHash(hash).expiresAt(NOW.plusSeconds(60)).build();
        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
        when(refreshTokenRepository.deleteByTokenHash(hash)).thenReturn(1);

        AuthResponse res = service.refresh("old");

        assertThat(res.refreshToken()).isNotEqualTo("old");
        verify(refreshTokenRepository).deleteByTokenHash(hash);
    }

    @Test
    void refreshLosingTheDeleteRaceIs401() {
        // Another request with the same token deleted the row first (0 rows deleted here)
        String hash = AuthService.hash("old");
        RefreshToken stored = RefreshToken.builder().user(user()).tokenHash(hash).expiresAt(NOW.plusSeconds(60)).build();
        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
        when(refreshTokenRepository.deleteByTokenHash(hash)).thenReturn(0);

        assertThatThrownBy(() -> service.refresh("old")).isInstanceOf(InvalidTokenException.class);
        verify(jwtService, never()).generateAccessToken(any());
    }

    @Test
    void expiredRefreshTokenIs401() {
        String hash = AuthService.hash("old");
        RefreshToken stored = RefreshToken.builder().user(user()).tokenHash(hash).expiresAt(NOW).build();
        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));
        when(refreshTokenRepository.deleteByTokenHash(hash)).thenReturn(1);

        assertThatThrownBy(() -> service.refresh("old"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("expired");
    }
}

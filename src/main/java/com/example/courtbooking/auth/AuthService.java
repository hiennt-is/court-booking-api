package com.example.courtbooking.auth;

import com.example.courtbooking.auth.dto.AuthResponse;
import com.example.courtbooking.auth.dto.LoginRequest;
import com.example.courtbooking.auth.dto.RegisterRequest;
import com.example.courtbooking.common.exception.ConflictException;
import com.example.courtbooking.common.exception.InvalidTokenException;
import com.example.courtbooking.security.JwtProperties;
import com.example.courtbooking.security.JwtService;
import com.example.courtbooking.security.UserPrincipal;
import com.example.courtbooking.user.Role;
import com.example.courtbooking.user.User;
import com.example.courtbooking.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final Clock clock;
    private final LoginAttemptService loginAttempts;

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        String email = req.email().trim().toLowerCase();
        if (userRepository.existsByEmail(email)) {
            throw new ConflictException("Email is already registered");
        }
        User user = userRepository.save(User.builder()
                .email(email)
                .passwordHash(passwordEncoder.encode(req.password()))
                .fullName(req.fullName().trim())
                .role(Role.USER) // self-registration can never create an ADMIN
                .build());
        return issueTokens(user);
    }

    /**
     * @param clientIp caller's IP, used with the email for brute-force protection (429 when locked)
     */
    @Transactional
    public AuthResponse login(LoginRequest req, String clientIp) {
        String email = req.email().trim().toLowerCase();
        loginAttempts.checkAllowed(email, clientIp);   // 429 while locked, even with the right password

        Authentication auth;
        try {
            auth = authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(email, req.password()));
        } catch (AuthenticationException e) {
            loginAttempts.recordFailure(email, clientIp);
            throw e;   // -> 401 "Invalid email or password"
        }
        loginAttempts.recordSuccess(email, clientIp);

        UserPrincipal principal = (UserPrincipal) auth.getPrincipal();
        return issueTokens(userRepository.getReferenceById(principal.id()), principal);
    }

    /**
     * Refresh token rotation: the old token is deleted and a new pair is issued.
     * Reusing an old refresh token therefore fails with 401.
     * The DELETE is the single point of truth: if two requests race with the same token,
     * the row lock makes the second one delete 0 rows and fail.
     */
    @Transactional(noRollbackFor = InvalidTokenException.class)
    public AuthResponse refresh(String rawRefreshToken) {
        String tokenHash = hash(rawRefreshToken);
        RefreshToken stored = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new InvalidTokenException("Invalid refresh token"));
        if (refreshTokenRepository.deleteByTokenHash(tokenHash) == 0) {
            throw new InvalidTokenException("Invalid refresh token");
        }
        if (stored.isExpired(clock.instant())) {
            throw new InvalidTokenException("Refresh token has expired");
        }
        return issueTokens(stored.getUser());
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokenRepository.deleteByTokenHash(hash(rawRefreshToken));
    }

    private AuthResponse issueTokens(User user) {
        return issueTokens(user, UserPrincipal.from(user));
    }

    private AuthResponse issueTokens(User user, UserPrincipal principal) {
        String accessToken = jwtService.generateAccessToken(principal);
        String refreshToken = newOpaqueToken();
        Instant expiresAt = clock.instant().plus(jwtProperties.refreshTokenTtl());
        refreshTokenRepository.save(RefreshToken.builder()
                .user(user)
                .tokenHash(hash(refreshToken))
                .expiresAt(expiresAt)
                .build());
        return AuthResponse.bearer(accessToken, refreshToken, jwtService.accessTokenTtlSeconds());
    }

    private static String newOpaqueToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}

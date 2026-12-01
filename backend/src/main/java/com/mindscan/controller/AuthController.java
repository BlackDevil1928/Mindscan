package com.mindscan.controller;

import com.mindscan.dto.Dtos;
import com.mindscan.model.User;
import com.mindscan.repository.UserRepository;
import com.mindscan.security.JwtUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.*;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Auth controller — public endpoints (no JWT required).
 *
 * POST /api/auth/register  → validates DTO (username + password constraints),
 *                            creates user with UUID public_id, returns JWT
 * POST /api/auth/login     → authenticates, returns JWT
 * POST /api/auth/consent   → records GDPR data-collection consent
 *
 * Validation constraints are defined in RegisterRequest / LoginRequest DTOs
 * and enforced by @Valid. Failures return 400 via GlobalExceptionHandler.
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
public class AuthController {

    private final UserRepository        userRepository;
    private final PasswordEncoder       passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtUtil               jwtUtil;

    // ── Register ───────────────────────────────────────────────────────────────

    @PostMapping("/register")
    public ResponseEntity<Dtos.AuthResponse> register(
            @Valid @RequestBody Dtos.RegisterRequest req) {

        // Case-insensitive username uniqueness check
        if (userRepository.existsByUsernameIgnoreCase(req.getUsername())) {
            return ResponseEntity.badRequest().body(
                Dtos.AuthResponse.builder()
                    .success(false)
                    .message("Username already taken. Please choose another.")
                    .build());
        }

        // Email resolution
        String email = (req.getEmail() != null && !req.getEmail().isBlank())
                ? req.getEmail().toLowerCase().trim()
                : req.getUsername().toLowerCase() + "@mindscan.app";

        if (userRepository.existsByEmail(email)) {
            email = req.getUsername().toLowerCase() + "_"
                    + System.currentTimeMillis() + "@mindscan.app";
        }

        // Build user — publicId is auto-generated as UUID in the entity default
        User user = User.builder()
                .username(req.getUsername().trim())
                .email(email)
                .password(passwordEncoder.encode(req.getPassword()))
                .dataConsent(false)
                .build();

        userRepository.save(user);
        log.info("Registered new user: username={} publicId={}", user.getUsername(), user.getPublicId());

        String token = jwtUtil.generateToken(user.getUsername());
        return ResponseEntity.ok(
            Dtos.AuthResponse.builder()
                .success(true)
                .message("Registration successful! Welcome to MindScan.")
                .token(token)
                .username(user.getUsername())
                .email(user.getEmail())
                .consentRequired(true)
                .build());
    }

    // ── Login ──────────────────────────────────────────────────────────────────

    @PostMapping("/login")
    public ResponseEntity<Dtos.AuthResponse> login(
            @Valid @RequestBody Dtos.LoginRequest req) {
        try {
            authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                    req.getUsername(), req.getPassword()));
        } catch (BadCredentialsException e) {
            return ResponseEntity.status(401).body(
                Dtos.AuthResponse.builder()
                    .success(false)
                    .message("Invalid username or password")
                    .build());
        } catch (AuthenticationException e) {
            return ResponseEntity.status(401).body(
                Dtos.AuthResponse.builder()
                    .success(false)
                    .message("Authentication failed")
                    .build());
        }

        User user = userRepository.findByUsername(req.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        String token = jwtUtil.generateToken(user.getUsername());
        log.info("User logged in: username={}", user.getUsername());

        return ResponseEntity.ok(
            Dtos.AuthResponse.builder()
                .success(true)
                .message("Login successful")
                .token(token)
                .username(user.getUsername())
                .email(user.getEmail())
                .consentRequired(!Boolean.TRUE.equals(user.getDataConsent()))
                .build());
    }

    // ── Consent ────────────────────────────────────────────────────────────────

    @PostMapping("/consent")
    public ResponseEntity<Dtos.ApiResponse<Void>> recordConsent(
            @RequestParam String username,
            @RequestParam boolean accepted) {

        User user = userRepository.findByUsername(username).orElse(null);
        if (user == null) {
            return ResponseEntity.badRequest().body(
                Dtos.ApiResponse.<Void>builder()
                    .success(false).message("User not found").build());
        }
        user.setDataConsent(accepted);
        user.setConsentGivenAt(LocalDateTime.now());
        userRepository.save(user);
        log.info("Consent {} by user: {}", accepted ? "ACCEPTED" : "DECLINED", username);

        return ResponseEntity.ok(
            Dtos.ApiResponse.<Void>builder()
                .success(true)
                .message(accepted
                    ? "Consent recorded. Data collection enabled."
                    : "Consent declined. No usage data will be collected.")
                .build());
    }
}

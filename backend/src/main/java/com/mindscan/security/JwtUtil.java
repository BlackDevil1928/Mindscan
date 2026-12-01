package com.mindscan.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * JWT Utility — single source of truth for token operations.
 *
 * ROOT-CAUSE FIX: JwtAuthFilter was calling jwtUtil.isTokenValid(token, username)
 * but the original JwtUtil only had isTokenValid(String token).
 * This class now exposes BOTH overloads so the filter compiles and works correctly.
 */
@Component
@Slf4j
public class JwtUtil {

    @Value("${jwt.secret}")
    private String jwtSecret;

    @Value("${jwt.expiration-ms}")
    private long jwtExpirationMs;

    private SecretKey getSigningKey() {
        byte[] keyBytes = Decoders.BASE64.decode(jwtSecret);
        return Keys.hmacShaKeyFor(keyBytes);
    }

    // ── Token Generation ───────────────────────────────────────────────────────

    public String generateToken(String username) {
        Map<String, Object> claims = new HashMap<>();
        return Jwts.builder()
                .claims(claims)
                .subject(username)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + jwtExpirationMs))
                .signWith(getSigningKey())
                .compact();
    }

    // ── Token Parsing ──────────────────────────────────────────────────────────

    public String extractUsername(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getSubject();
    }

    private Date extractExpiration(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getExpiration();
    }

    // ── Validation (all 3 overloads for complete API) ──────────────────────────

    /** Structural + expiry check only — no subject match. */
    public boolean isTokenValid(String token) {
        try {
            Jwts.parser().verifyWith(getSigningKey()).build().parseSignedClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("JWT invalid: {}", e.getMessage());
            return false;
        }
    }

    /**
     * FIX: The missing overload that JwtAuthFilter was calling.
     * Validates structure, expiry, AND that subject matches the given username.
     */
    public boolean isTokenValid(String token, String username) {
        try {
            String subject = extractUsername(token);
            Date   expiry  = extractExpiration(token);
            return subject.equals(username) && expiry.after(new Date());
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("JWT invalid for user={}: {}", username, e.getMessage());
            return false;
        }
    }

    /** Spring Security UserDetails variant — delegates to the String overload. */
    public boolean validateToken(String token, UserDetails userDetails) {
        return isTokenValid(token, userDetails.getUsername());
    }
}

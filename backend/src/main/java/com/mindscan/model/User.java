package com.mindscan.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * User entity.
 *
 * ID Generation strategy: IDENTITY (auto-increment by MySQL).
 * A UUID-based public identifier (public_id) is also stored so that
 * internal auto-increment IDs are never exposed in API responses.
 *
 * Column-level constraints (DB layer):
 *   username — NOT NULL, UNIQUE, length ≤ 50, check constraint for allowed chars
 *   email    — NOT NULL, UNIQUE, length ≤ 100
 *   password — NOT NULL  (bcrypt hash is always 60 chars)
 */
@Entity
@Table(
    name = "users",
    indexes = {
        @Index(name = "idx_users_username", columnList = "username"),
        @Index(name = "idx_users_email",    columnList = "email"),
        @Index(name = "idx_users_public_id",columnList = "public_id")
    }
)
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class User {

    /**
     * Internal surrogate key — AUTO_INCREMENT (IDENTITY).
     * Never exposed in API responses; use publicId instead.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Public-facing UUID — safe to expose in URLs / API responses.
     * Generated once at entity creation; immutable thereafter.
     *
     * Using @Column(updatable=false) + server-side UUID prevents
     * clients from controlling or guessing sequential IDs.
     */
    @Column(name = "public_id", nullable = false, unique = true,
            updatable = false, length = 36)
    @Builder.Default
    private String publicId = java.util.UUID.randomUUID().toString();

    /**
     * Username — 3–20 chars, letters/digits/underscore, starts with letter.
     * DB-level UNIQUE constraint + application-level @Pattern in RegisterRequest DTO.
     */
    @Column(nullable = false, unique = true, length = 50)
    @NotBlank
    @Size(min = 3, max = 50)
    private String username;

    /**
     * Email — unique, max 100 chars.
     */
    @Column(nullable = false, unique = true, length = 100)
    @NotBlank
    private String email;

    /**
     * BCrypt password hash — always 60 chars.
     * The plaintext password is validated in the DTO before hashing.
     */
    @Column(nullable = false, length = 60)
    @NotBlank
    private String password;

    // User consent for data collection (GDPR/privacy)
    @Column(name = "data_consent", nullable = false)
    @Builder.Default
    private Boolean dataConsent = false;

    @Column(name = "consent_given_at")
    private LocalDateTime consentGivenAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    // Relationships
    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @ToString.Exclude @EqualsAndHashCode.Exclude @Builder.Default
    private List<StressHistory> stressHistories = new ArrayList<>();

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @ToString.Exclude @EqualsAndHashCode.Exclude @Builder.Default
    private List<UserBehaviorData> behaviorData = new ArrayList<>();
}

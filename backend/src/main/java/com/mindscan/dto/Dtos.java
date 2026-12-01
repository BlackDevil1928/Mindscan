package com.mindscan.dto;

import jakarta.validation.constraints.*;
import lombok.*;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * All Data Transfer Objects for MindScan API.
 *
 * Validation constraints applied at DTO level (enforced by @Valid in controllers):
 *
 *  RegisterRequest:
 *    username — 3–20 chars, alphanumeric + underscore only, no leading/trailing underscore
 *    password — 8–72 chars, must contain uppercase, lowercase, digit, special char
 *    email    — valid email format (optional field)
 *
 *  StressPredictRequest:
 *    All numeric inputs have @NotNull + range guards (@DecimalMin/@DecimalMax)
 */
public class Dtos {

    // ── Auth ──────────────────────────────────────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class RegisterRequest {

        @NotBlank(message = "Username is required")
        @Size(min = 3, max = 20, message = "Username must be 3–20 characters")
        @Pattern(
            regexp  = "^[a-zA-Z][a-zA-Z0-9_]{1,18}[a-zA-Z0-9]$",
            message = "Username must start with a letter, end with a letter or digit, "
                    + "and contain only letters, digits, and underscores (3–20 chars)"
        )
        private String username;

        @Email(message = "Email must be a valid email address")
        private String email;

        @NotBlank(message = "Password is required")
        @Size(min = 8, max = 72,
              message = "Password must be 8–72 characters")
        @Pattern(
            regexp  = "^(?=.*[A-Z])(?=.*[a-z])(?=.*\\d)(?=.*[@#$%^&+=!*()_\\-])[^\\s]{8,72}$",
            message = "Password must contain at least one uppercase letter, "
                    + "one lowercase letter, one digit, and one special character "
                    + "(@#$%^&+=!*()_-) with no spaces"
        )
        private String password;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class LoginRequest {
        @NotBlank(message = "Username is required")
        private String username;

        @NotBlank(message = "Password is required")
        @Size(max = 72, message = "Password cannot exceed 72 characters")
        private String password;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class AuthResponse {
        private String  token;
        private String  username;
        private String  email;
        private String  message;
        private boolean success;
        private boolean consentRequired;
    }

    // ── Stress Prediction ─────────────────────────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class StressPredictRequest {

        @NotNull(message = "sleepDuration is required")
        @DecimalMin(value = "0.0",  message = "sleepDuration must be ≥ 0")
        @DecimalMax(value = "24.0", message = "sleepDuration must be ≤ 24")
        private Double sleepDuration;

        @NotNull(message = "sleepQuality is required")
        @DecimalMin(value = "1.0",  message = "sleepQuality must be ≥ 1")
        @DecimalMax(value = "10.0", message = "sleepQuality must be ≤ 10")
        private Double sleepQuality;

        @NotNull(message = "physicalActivity is required")
        @DecimalMin(value = "0.0",   message = "physicalActivity must be ≥ 0")
        @DecimalMax(value = "300.0", message = "physicalActivity must be ≤ 300")
        private Double physicalActivity;

        @NotNull(message = "dailySteps is required")
        @DecimalMin(value = "0.0", message = "dailySteps must be ≥ 0")
        private Double dailySteps;

        @NotNull(message = "screenTime is required")
        @DecimalMin(value = "0.0",  message = "screenTime must be ≥ 0")
        @DecimalMax(value = "24.0", message = "screenTime must be ≤ 24")
        private Double screenTime;

        @NotNull(message = "phoneBeforeSleep is required")
        @DecimalMin(value = "0.0",   message = "phoneBeforeSleep must be ≥ 0")
        @DecimalMax(value = "240.0", message = "phoneBeforeSleep must be ≤ 240")
        private Double phoneBeforeSleep;

        @NotNull(message = "mentalFatigue is required")
        @DecimalMin(value = "1.0",  message = "mentalFatigue must be ≥ 1")
        @DecimalMax(value = "10.0", message = "mentalFatigue must be ≤ 10")
        private Double mentalFatigue;

        @NotNull(message = "caffeineIntake is required")
        @DecimalMin(value = "0.0",  message = "caffeineIntake must be ≥ 0")
        @DecimalMax(value = "20.0", message = "caffeineIntake must be ≤ 20")
        private Double caffeineIntake;

        @NotNull(message = "notifications is required")
        @DecimalMin(value = "0.0", message = "notifications must be ≥ 0")
        private Double notifications;

        @NotNull(message = "age is required")
        @DecimalMin(value = "10.0",  message = "age must be ≥ 10")
        @DecimalMax(value = "100.0", message = "age must be ≤ 100")
        private Double age;

        @NotNull(message = "gender is required (0 = female, 1 = male)")
        @Min(value = 0, message = "gender must be 0 or 1")
        @Max(value = 1, message = "gender must be 0 or 1")
        private Integer gender;

        // Optional — auto-collected from device; default applied in service
        private Double socialMediaHours;
        private Double gamingHours;
        private Double productivityHours;

        // Per-app breakdown (auto-collected from Android UsageStatsManager)
        private Double instagramHours;
        private Double whatsappHours;
        private Double youtubeHours;
        private Double snapchatHours;
        private Double facebookHours;
        private Double tiktokHours;
        private Double entertainmentHours;
        private Double messagingHours;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class StressPredictResponse {
        private Long                id;
        private String              stressLevel;
        private Double              stressScore;        // final combined score (70% digital + 30% lifestyle)
        private Double              digitalStressScore; // score from social media / app usage only
        private Double              lifestyleScore;     // score from ML model (sleep, fatigue etc.)
        private Double              confidence;
        private Map<String, Double> probabilities;
        private List<String>        recommendations;
        private String              insight;
        private List<String>        reasons;
        private LocalDateTime       createdAt;
        private boolean             success;
        private String              message;
    }

    // ── History & Stats ───────────────────────────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class StressHistoryItem {
        private Long   id;
        private String stressLevel;
        private Double stressScore;
        private Double confidence;
        private Double sleepDuration;
        private Double sleepQuality;
        private Double screenTime;
        private Double phoneBeforeSleep;
        private Double mentalFatigue;
        private Double physicalActivity;
        private Double dailySteps;
        private Double caffeineIntake;
        private Double notifications;
        private Double socialMediaHours;
        private Double gamingHours;
        private Double productivityHours;
        private Map<String, Double> probabilities;
        private List<String>        recommendations;
        private String              insight;
        private List<String>        reasons;
        private LocalDateTime       createdAt;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class HistoryResponse {
        private List<StressHistoryItem> history;
        private long    totalCount;
        private boolean success;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class StatsResponse {
        private long   totalPredictions;
        private Double averageStressScore;
        private Map<String, Long>       stressLevelCounts;
        private String                  dominantStressLevel;
        private List<StressHistoryItem> last7Days;
        private boolean                 success;
    }

    // ── Behavior Data ─────────────────────────────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class BehaviorDataItem {
        private Long          id;
        private LocalDate     recordDate;
        private Double        sleepDuration;
        private Double        sleepQuality;
        private Double        totalScreenTime;
        private Double        socialMediaHours;
        private Double        gamingHours;
        private Double        productivityHours;
        private Double        instagramHours;
        private Double        whatsappHours;
        private Double        youtubeHours;
        private Double        snapchatHours;
        private Double        facebookHours;
        private Double        tiktokHours;
        private Double        entertainmentHours;
        private Double        messagingHours;
        private Double        notificationsCount;
        private LocalDateTime createdAt;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class BehaviorHistoryResponse {
        private List<BehaviorDataItem> data;
        private boolean success;
    }

    // ── App Trend ─────────────────────────────────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class AppTrendPoint {
        private String date;
        private Double hours;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class AppTrendResponse {
        private String              appName;
        private List<AppTrendPoint> trend;
        private Double              avgHours;
        private Double              totalHours;
        private boolean             success;
    }

    // ── ML Internal (backend ↔ ML service) ───────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class MlPredictRequest {
        private double age;
        private double sleep_duration;
        private double quality_of_sleep;
        private double physical_activity_level;
        private double daily_steps;
        private double daily_screen_time_hours;
        private double social_media_usage_hours;
        private double gaming_app_usage_hours;
        private double productivity_app_usage_hours;
        private double mental_fatigue_score;
        private double phone_before_sleep_min;
    }

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class MlPredictResponse {
        private String              stress_level;
        private Double              stress_score;
        private Double              confidence;
        private Map<String, Double> probabilities;
        private List<String>        recommendations;
        private List<String>        reasons;
    }

    // ── Generic wrapper ───────────────────────────────────────────────────────

    @Data @NoArgsConstructor @AllArgsConstructor @Builder
    public static class ApiResponse<T> {
        private boolean success;
        private String  message;
        private T       data;
    }
}
package com.mindscan.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mindscan.dto.Dtos.*;
import com.mindscan.model.StressHistory;
import com.mindscan.model.User;
import com.mindscan.repository.StressHistoryRepository;
import com.mindscan.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Orchestrates:  Android → Backend → ML → persist → respond
 *
 * Flow:
 *   1. Save today's behavior snapshot
 *   2. Build ML payload  (field names match the FastAPI PredictRequest exactly)
 *   3. POST to ML service /predict
 *   4. Merge ML recommendations with rule-based ones
 *   5. Generate a human-readable insight sentence
 *   6. Persist to stress_history
 *   7. Return full StressPredictResponse to Android
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StressService {

    private final StressHistoryRepository historyRepo;
    private final UserRepository          userRepo;
    private final RecommendationService   recommendationService;
    private final InsightService          insightService;
    private final BehaviorService         behaviorService;

    @Value("${ml.service.url}")
    private String mlServiceUrl;

    private final ObjectMapper mapper     = new ObjectMapper();
    private final HttpClient   httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30)).build();

    // ── Predict ────────────────────────────────────────────────────────────────

    public StressPredictResponse predict(StressPredictRequest req, String username) {
        try {
            // 1. Persist behavioral snapshot for the day
            behaviorService.saveBehaviorData(req, username);

            // 2. Build ML payload
            Map<String, Object> mlBody = buildMlPayload(req);
            log.info("Predicting for user={} sleep={}h screen={}h social={}h fatigue={}",
                    username, req.getSleepDuration(), req.getScreenTime(),
                    req.getSocialMediaHours(), req.getMentalFatigue());

            // 3. Call ML service
            HttpRequest httpReq = HttpRequest.newBuilder()
                    .uri(URI.create(mlServiceUrl + "/predict"))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(60))
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(mlBody)))
                    .build();

            HttpResponse<String> resp = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                throw new RuntimeException("ML service returned " + resp.statusCode() + ": " + resp.body());
            }

            MlPredictResponse ml = mapper.readValue(resp.body(), MlPredictResponse.class);

            // 4. Calculate Digital Stress Score (0–100) from app usage only
            double digitalScore = calculateDigitalStressScore(req);

            // 5. Lifestyle score = ML model output (already 0–100)
            double lifestyleScore = ml.getStress_score() != null ? ml.getStress_score() : 50.0;

            // 6. Combined score: 70% digital + 30% lifestyle
            double combinedScore = Math.round((digitalScore * 0.70 + lifestyleScore * 0.30) * 10.0) / 10.0;
            combinedScore = Math.max(0, Math.min(100, combinedScore));

            // 7. Derive final stress level from combined score
            String finalLevel = combinedScore >= 80 ? "High" : combinedScore >= 55 ? "Medium" : "Low";

            // 8. Get AI recommendations using combined context
            List<String> allRecs = recommendationService.generateRecommendations(req, finalLevel);

            // 9. Generate insight sentence
            String insight = insightService.generateInsight(req, finalLevel);

            // 10. Build top reasons list for Android display
            List<String> reasons = buildReasons(req, finalLevel);

            log.info("Scores: digital={} lifestyle={} combined={} level={}",
                    digitalScore, lifestyleScore, combinedScore, finalLevel);

            // 11. Persist
            User user = userRepo.findByUsername(username).orElseThrow();
            StressHistory h = StressHistory.builder()
                    .user(user)
                    .stressLevel(finalLevel)
                    .stressScore(combinedScore)
                    .confidence(ml.getConfidence())
                    .sleepDuration(req.getSleepDuration())
                    .sleepQuality(req.getSleepQuality())
                    .screenTime(req.getScreenTime())
                    .phoneBeforeSleep(req.getPhoneBeforeSleep())
                    .mentalFatigue(req.getMentalFatigue())
                    .physicalActivity(req.getPhysicalActivity())
                    .dailySteps(req.getDailySteps())
                    .caffeineIntake(req.getCaffeineIntake())
                    .notifications(req.getNotifications())
                    .socialMediaHours(req.getSocialMediaHours())
                    .gamingHours(req.getGamingHours())
                    .productivityHours(req.getProductivityHours())
                    .age(req.getAge())
                    .gender(req.getGender())
                    .insight(insight)
                    .recommendations(allRecs)
                    .build();
            h.setProbabilities(ml.getProbabilities());
            historyRepo.save(h);

            log.info("Prediction saved: user={} level={} combined={} digital={} lifestyle={}",
                    username, finalLevel, combinedScore, digitalScore, lifestyleScore);

            return StressPredictResponse.builder()
                    .id(h.getId())
                    .stressLevel(finalLevel)
                    .stressScore(combinedScore)
                    .digitalStressScore(digitalScore)
                    .lifestyleScore(Math.round(lifestyleScore * 10.0) / 10.0)
                    .confidence(ml.getConfidence())
                    .probabilities(ml.getProbabilities())
                    .recommendations(allRecs)
                    .insight(insight)
                    .reasons(reasons)
                    .createdAt(h.getCreatedAt())
                    .success(true)
                    .message("Prediction successful")
                    .build();

        } catch (Exception e) {
            log.error("Prediction failed for user={}: {}", username, e.getMessage(), e);
            throw new RuntimeException("Prediction failed: " + e.getMessage());
        }
    }

    // ── History ────────────────────────────────────────────────────────────────

    public HistoryResponse getHistory(String username) {
        User user = userRepo.findByUsername(username).orElseThrow();
        List<StressHistory> all = historyRepo.findTop30ByUserOrderByCreatedAtDesc(user);
        return HistoryResponse.builder()
                .history(all.stream().map(this::toItem).collect(Collectors.toList()))
                .totalCount(historyRepo.countByUser(user))
                .success(true)
                .build();
    }

    // ── Stats ──────────────────────────────────────────────────────────────────

    public StatsResponse getStats(String username) {
        User user = userRepo.findByUsername(username).orElseThrow();
        List<StressHistory> all = historyRepo.findTop30ByUserOrderByCreatedAtDesc(user);

        Map<String, Long> counts = all.stream()
                .collect(Collectors.groupingBy(StressHistory::getStressLevel, Collectors.counting()));

        String dominant = counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("N/A");

        double avg = all.stream().mapToDouble(StressHistory::getStressScore).average().orElse(0);

        LocalDateTime sevenDaysAgo = LocalDateTime.now().minusDays(7);
        List<StressHistory> last7 = historyRepo.findRecentByUser(user, sevenDaysAgo);

        return StatsResponse.builder()
                .totalPredictions(historyRepo.countByUser(user))
                .averageStressScore(Math.round(avg * 100.0) / 100.0)
                .stressLevelCounts(counts)
                .dominantStressLevel(dominant)
                .last7Days(last7.stream().map(this::toItem).collect(Collectors.toList()))
                .success(true)
                .build();
    }

    // ── Private helpers ────────────────────────────────────────────────────────

    /**
     * Calculates a Digital Stress Score (0–100) purely from app usage behaviour.
     * This is the PRIMARY score driver (70% weight in final score).
     *
     * Scoring logic based on published research on social media and stress:
     *  - Instagram/TikTok > 1.5h  → high stress contribution
     *  - YouTube > 2h             → medium contribution
     *  - Total social > 3h        → high contribution
     *  - Phone before sleep > 60m → significant contribution
     *  - Screen time > 5h         → moderate contribution
     *  - Gaming > 2h              → moderate contribution
     */
    private double calculateDigitalStressScore(StressPredictRequest req) {
        double score = 0.0;

        // Instagram (max 25 points) — strongest predictor per research
        double insta = orDefault(req.getInstagramHours(), 0.0);
        if      (insta >= 3.0) score += 25;
        else if (insta >= 2.0) score += 18;
        else if (insta >= 1.5) score += 12;
        else if (insta >= 1.0) score += 7;
        else if (insta >= 0.5) score += 3;

        // TikTok (max 25 points) — short-form video = high stress
        double tiktok = orDefault(req.getTiktokHours(), 0.0);
        if      (tiktok >= 3.0) score += 25;
        else if (tiktok >= 2.0) score += 18;
        else if (tiktok >= 1.5) score += 12;
        else if (tiktok >= 1.0) score += 7;
        else if (tiktok >= 0.5) score += 3;

        // Total social media (max 20 points)
        double social = orDefault(req.getSocialMediaHours(), 0.0);
        if      (social >= 5.0) score += 20;
        else if (social >= 4.0) score += 15;
        else if (social >= 3.0) score += 10;
        else if (social >= 2.0) score += 5;

        // YouTube (max 10 points)
        double youtube = orDefault(req.getYoutubeHours(), 0.0);
        if      (youtube >= 4.0) score += 10;
        else if (youtube >= 2.0) score += 6;
        else if (youtube >= 1.0) score += 3;

        // Phone before sleep (max 10 points)
        double phoneBeforeSleep = orDefault(req.getPhoneBeforeSleep(), 0.0);
        if      (phoneBeforeSleep >= 120) score += 10;
        else if (phoneBeforeSleep >= 60)  score += 7;
        else if (phoneBeforeSleep >= 30)  score += 3;

        // Total screen time (max 10 points)
        double screen = orDefault(req.getScreenTime(), 0.0);
        if      (screen >= 10.0) score += 10;
        else if (screen >= 7.0)  score += 7;
        else if (screen >= 5.0)  score += 4;

        // Cap at 100
        return Math.min(100.0, Math.round(score * 10.0) / 10.0);
    }

    private Map<String, Object> buildMlPayload(StressPredictRequest req) {
        Map<String, Object> body = new HashMap<>();
        // Core 11 raw features (match FastAPI PredictRequest field names exactly)
        body.put("age",                          req.getAge());
        body.put("sleep_duration",               req.getSleepDuration());
        body.put("quality_of_sleep",             req.getSleepQuality());
        body.put("physical_activity_level",      req.getPhysicalActivity());
        body.put("daily_steps",                  req.getDailySteps());
        body.put("daily_screen_time_hours",      req.getScreenTime());
        body.put("social_media_usage_hours",     orDefault(req.getSocialMediaHours(), 1.0));
        body.put("gaming_app_usage_hours",       orDefault(req.getGamingHours(), 0.5));
        body.put("productivity_app_usage_hours", orDefault(req.getProductivityHours(), 1.0));
        body.put("mental_fatigue_score",         req.getMentalFatigue());
        body.put("phone_before_sleep_min",       req.getPhoneBeforeSleep());
        // Extra fields used by ML recommendation engine
        body.put("caffeine_intake",              orDefault(req.getCaffeineIntake(), 2.0));
        body.put("notifications",                orDefault(req.getNotifications(), 50.0));
        return body;
    }

    private double orDefault(Double val, double def) {
        return (val != null) ? val : def;
    }

    private List<String> mergeRecommendations(List<String> mlRecs, List<String> ruleRecs) {
        List<String> merged = new ArrayList<>();
        if (mlRecs   != null) merged.addAll(mlRecs);
        if (ruleRecs != null) ruleRecs.forEach(r -> { if (!merged.contains(r)) merged.add(r); });
        return merged.stream().limit(6).collect(Collectors.toList());
    }

    /**
     * Builds a concise list of top 3 contributing factors for the Android "reasons" card.
     * Ordered by severity descending.
     */
    private List<String> buildReasons(StressPredictRequest req, String level) {
        List<String[]> factors = new ArrayList<>(); // [label, severity]

        if (req.getSleepDuration() < 6.0)   factors.add(new String[]{"Low sleep (" + String.format("%.1f", req.getSleepDuration()) + "h)", "HIGH"});
        else if (req.getSleepDuration() < 7) factors.add(new String[]{"Poor sleep (" + String.format("%.1f", req.getSleepDuration()) + "h)", "MED"});

        if (req.getMentalFatigue() >= 8.0)  factors.add(new String[]{"High mental fatigue (" + req.getMentalFatigue().intValue() + "/10)", "HIGH"});
        else if (req.getMentalFatigue() >= 6) factors.add(new String[]{"Elevated fatigue (" + req.getMentalFatigue().intValue() + "/10)", "MED"});

        Double sm = req.getSocialMediaHours();
        if (sm != null && sm > 3.0)  factors.add(new String[]{"Excessive social media (" + String.format("%.1f", sm) + "h)", "HIGH"});
        else if (sm != null && sm > 2.0) factors.add(new String[]{"High social media (" + String.format("%.1f", sm) + "h)", "MED"});

        if (req.getScreenTime() > 8.0) factors.add(new String[]{"Very high screen time (" + String.format("%.1f", req.getScreenTime()) + "h)", "HIGH"});
        else if (req.getScreenTime() > 5.0) factors.add(new String[]{"High screen time (" + String.format("%.1f", req.getScreenTime()) + "h)", "MED"});

        if (req.getPhoneBeforeSleep() > 60.0) factors.add(new String[]{"Phone before bed (" + req.getPhoneBeforeSleep().intValue() + "m)", "MED"});
        if (req.getDailySteps() < 4000)       factors.add(new String[]{"Low activity (" + req.getDailySteps().intValue() + " steps)", "LOW"});

        return factors.stream()
                .sorted(Comparator.comparing(a -> a[1].equals("HIGH") ? 0 : a[1].equals("MED") ? 1 : 2))
                .limit(3)
                .map(a -> a[0])
                .collect(Collectors.toList());
    }

    private StressHistoryItem toItem(StressHistory h) {
        return StressHistoryItem.builder()
                .id(h.getId()).stressLevel(h.getStressLevel()).stressScore(h.getStressScore())
                .confidence(h.getConfidence()).sleepDuration(h.getSleepDuration())
                .sleepQuality(h.getSleepQuality()).screenTime(h.getScreenTime())
                .phoneBeforeSleep(h.getPhoneBeforeSleep()).mentalFatigue(h.getMentalFatigue())
                .physicalActivity(h.getPhysicalActivity()).dailySteps(h.getDailySteps())
                .caffeineIntake(h.getCaffeineIntake()).notifications(h.getNotifications())
                .socialMediaHours(h.getSocialMediaHours()).gamingHours(h.getGamingHours())
                .productivityHours(h.getProductivityHours())
                .probabilities(h.getProbabilities())
                .recommendations(h.getRecommendations())
                .insight(h.getInsight())
                .createdAt(h.getCreatedAt())
                .build();
    }
}

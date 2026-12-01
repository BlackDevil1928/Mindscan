package com.mindscan.service;

import com.mindscan.dto.Dtos;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Service
@Slf4j
public class RecommendationService {

    @Value("${gemini.api.key}")
    private String geminiApiKey;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    private static final String GEMINI_URL =
    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=";

    /**
     * Tries Gemini first. Falls back to rule-based if Gemini fails/times out.
     */
    public List<String> generateRecommendations(Dtos.StressPredictRequest req, String stressLevel) {
        try {
            List<String> geminiRecs = callGemini(req, stressLevel);
            if (geminiRecs != null && !geminiRecs.isEmpty()) return geminiRecs;
        } catch (Exception e) {
            log.warn("Gemini API failed ({}): {} — using rule-based fallback",
                    e.getClass().getSimpleName(), e.getMessage());
        }
        return ruleBased(req, stressLevel);
    }

    // ── Gemini Call ───────────────────────────────────────────────────────────

    private List<String> callGemini(Dtos.StressPredictRequest req, String stressLevel) throws Exception {
        String prompt = buildPrompt(req, stressLevel);

        String body = """
            {
              "contents": [{
                "parts": [{"text": %s}]
              }],
              "generationConfig": {
                "temperature": 0.7,
                "maxOutputTokens": 400
              }
            }
            """.formatted(mapper.writeValueAsString(prompt));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(GEMINI_URL + geminiApiKey))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .timeout(Duration.ofSeconds(8))
                .build();

        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
    log.warn("Gemini returned status {}: {}", response.statusCode(), response.body());
    return null;
}
log.info("Gemini raw response: {}", response.body().substring(0, Math.min(200, response.body().length())));

        JsonNode root = mapper.readTree(response.body());
        String text = root
                .path("candidates").get(0)
                .path("content")
                .path("parts").get(0)
                .path("text").asText("");

        return parseGeminiResponse(text);
    }

    private String buildPrompt(Dtos.StressPredictRequest req, String stressLevel) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a digital wellness and mental health advisor specializing in social media stress. ");
        sb.append("This app predicts stress primarily from a user's social media and digital behaviour. ");
        sb.append("Here is today's digital usage data for a college student:\n\n");

        // PRIMARY — Social media data (most important)
        sb.append("=== DIGITAL BEHAVIOUR (Primary Stress Drivers) ===\n");
        sb.append("Total Screen Time: ").append(req.getScreenTime()).append(" hours\n");
        if (req.getInstagramHours() != null && req.getInstagramHours() > 0)
            sb.append("Instagram: ").append(req.getInstagramHours()).append(" hours\n");
        if (req.getTiktokHours() != null && req.getTiktokHours() > 0)
            sb.append("TikTok: ").append(req.getTiktokHours()).append(" hours\n");
        if (req.getYoutubeHours() != null && req.getYoutubeHours() > 0)
            sb.append("YouTube: ").append(req.getYoutubeHours()).append(" hours\n");
        if (req.getWhatsappHours() != null && req.getWhatsappHours() > 0)
            sb.append("WhatsApp: ").append(req.getWhatsappHours()).append(" hours\n");
        if (req.getSnapchatHours() != null && req.getSnapchatHours() > 0)
            sb.append("Snapchat: ").append(req.getSnapchatHours()).append(" hours\n");
        if (req.getFacebookHours() != null && req.getFacebookHours() > 0)
            sb.append("Facebook: ").append(req.getFacebookHours()).append(" hours\n");
        if (req.getGamingHours() != null && req.getGamingHours() > 0)
            sb.append("Gaming: ").append(req.getGamingHours()).append(" hours\n");
        sb.append("Phone use before sleep: ").append(req.getPhoneBeforeSleep()).append(" minutes\n");

        // SECONDARY — Lifestyle data
        sb.append("\n=== LIFESTYLE (Secondary Factors) ===\n");
        sb.append("Sleep: ").append(req.getSleepDuration()).append(" hours (quality: ")
          .append(req.getSleepQuality()).append("/10)\n");
        sb.append("Mental Fatigue: ").append(req.getMentalFatigue()).append("/10\n");
        sb.append("Physical Activity: ").append(req.getPhysicalActivity()).append(" min/day\n");
        sb.append("Daily Steps: ").append(req.getDailySteps().intValue()).append("\n");

        sb.append("\nOverall Stress Level: ").append(stressLevel).append("\n");

        sb.append("\nGive exactly 3 specific, actionable recommendations. Rules:\n");
        sb.append("- FOCUS primarily on reducing social media and screen time stress\n");
        sb.append("- Reference the user's ACTUAL app usage numbers (e.g. 'Your 2.5h on Instagram...')\n");
        sb.append("- Each must start with a relevant emoji\n");
        sb.append("- 1-2 sentences max per recommendation\n");
        sb.append("- Be numbered 1. 2. 3.\n");
        sb.append("- Must be practical for a college student\n");
        sb.append("Return ONLY the 3 numbered recommendations, nothing else.");

        return sb.toString();
    }

    private List<String> parseGeminiResponse(String text) {
        List<String> recs = new ArrayList<>();
        if (text == null || text.isBlank()) return recs;

        // Split by numbered lines: "1." "2." "3."
        String[] lines = text.split("\\n");
        for (String line : lines) {
            line = line.trim();
            if (line.matches("^[123][\\.\\)].*") && line.length() > 3) {
                // Remove the number prefix
                String rec = line.replaceFirst("^[123][\\.\\)]\\s*", "").trim();
                if (!rec.isBlank()) recs.add(rec);
            }
        }

        // Fallback: if parsing failed, just return the whole text split by lines
        if (recs.isEmpty()) {
            for (String line : lines) {
                line = line.trim();
                if (line.length() > 10) recs.add(line);
            }
        }

        return recs.stream().limit(3).toList();
    }

    // ── Rule-Based Fallback ───────────────────────────────────────────────────

    private List<String> ruleBased(Dtos.StressPredictRequest req, String stressLevel) {
        List<String> recs = new ArrayList<>();

        if (req.getSleepDuration() < 6.0)
            recs.add("🌙 Sleeping under 6 hours is a major stress driver. Aim for 7–9 hours tonight.");
        else if (req.getSleepDuration() < 7.0)
            recs.add("😴 Try going to bed 30 minutes earlier — you're close to the healthy range.");

        if (req.getScreenTime() > 7.0)
            recs.add("📵 Screen time is very high. Set app timers and aim for under 5 hours of recreational use.");
        else if (req.getScreenTime() > 5.0)
            recs.add("📱 Take a 5-minute screen break every hour to reduce digital fatigue.");

        if (req.getPhoneBeforeSleep() > 60.0)
            recs.add("📴 Avoid phone use 1 hour before bed — blue light delays sleep onset.");

        if (req.getMentalFatigue() >= 8.0)
            recs.add("🧘 High mental fatigue. Try 10 minutes of box breathing: inhale 4s → hold 4s → exhale 4s → hold 4s.");
        else if (req.getMentalFatigue() >= 6.0)
            recs.add("🧠 Elevated fatigue. Short mindfulness breaks during the day help reset focus.");

        if (req.getDailySteps() < 5000 || req.getPhysicalActivity() < 30.0)
            recs.add("🚶 Low activity detected. 8,000 steps or 30 minutes of walking daily lowers cortisol significantly.");

        if (req.getCaffeineIntake() >= 4.0)
            recs.add("☕ High caffeine elevates cortisol. Cap at 2–3 cups and avoid caffeine after 2 PM.");

        if ("High".equals(stressLevel))
            recs.add("⚠️ High stress detected. Prioritise sleep, reduce screen time, and consider speaking with someone you trust.");

        if (recs.isEmpty()) {
            recs.add("✅ Your metrics look healthy. Keep up the great habits!");
            recs.add("💪 Continue your current sleep and activity routine.");
        }

        return recs;
    }
}
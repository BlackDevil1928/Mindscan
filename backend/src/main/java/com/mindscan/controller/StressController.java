package com.mindscan.controller;

import com.mindscan.dto.Dtos;
import com.mindscan.service.StressService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/**
 * Stress API — all endpoints require JWT.
 *
 * POST /api/stress/predict   → run prediction (main endpoint)
 * GET  /api/stress/history   → last 30 predictions
 * GET  /api/stress/stats     → aggregated stats
 *
 * JSON contract:
 *   Request:  StressPredictRequest  (validated via @Valid)
 *   Response: StressPredictResponse { stressLevel, stressScore, confidence,
 *                                     probabilities, recommendations, insight, reasons }
 */
@RestController
@RequestMapping("/api/stress")
@RequiredArgsConstructor
@Slf4j
public class StressController {

    private final StressService stressService;

    @PostMapping("/predict")
    public ResponseEntity<Dtos.StressPredictResponse> predict(
            @Valid @RequestBody Dtos.StressPredictRequest req,
            @AuthenticationPrincipal UserDetails ud) {
        log.info("POST /api/stress/predict user={}", ud.getUsername());
        return ResponseEntity.ok(stressService.predict(req, ud.getUsername()));
    }

    @GetMapping("/history")
    public ResponseEntity<Dtos.HistoryResponse> getHistory(
            @AuthenticationPrincipal UserDetails ud) {
        return ResponseEntity.ok(stressService.getHistory(ud.getUsername()));
    }

    @GetMapping("/stats")
    public ResponseEntity<Dtos.StatsResponse> getStats(
            @AuthenticationPrincipal UserDetails ud) {
        return ResponseEntity.ok(stressService.getStats(ud.getUsername()));
    }
}

package com.mindscan.controller;

import com.mindscan.dto.Dtos.*;
import com.mindscan.service.BehaviorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/**
 * Behavior data API — all endpoints require JWT.
 *
 * GET /api/behavior/history             → last 30 days behavior records
 * GET /api/behavior/trend?app=X&days=7  → per-app usage trend
 *   Supported app names: instagram, whatsapp, youtube, snapchat, facebook,
 *                        tiktok, social_media, gaming, productivity, entertainment, messaging
 */
@RestController
@RequestMapping("/api/behavior")
@RequiredArgsConstructor
@Slf4j
public class BehaviorController {

    private final BehaviorService behaviorService;

    @GetMapping("/history")
    public ResponseEntity<BehaviorHistoryResponse> getHistory(
            @AuthenticationPrincipal UserDetails ud) {
        return ResponseEntity.ok(behaviorService.getBehaviorHistory(ud.getUsername()));
    }

    @GetMapping("/trend")
    public ResponseEntity<AppTrendResponse> getAppTrend(
            @RequestParam String app,
            @RequestParam(defaultValue = "7") int days,
            @AuthenticationPrincipal UserDetails ud) {
        if (days < 1 || days > 90)
            throw new IllegalArgumentException("days must be between 1 and 90");
        return ResponseEntity.ok(behaviorService.getAppTrend(app, ud.getUsername(), days));
    }
}

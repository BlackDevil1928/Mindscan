package com.mindscan.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple in-memory rate limiter.
 * Auth endpoints : 10 req / min per IP  (brute-force protection)
 * Predict endpoint: 30 req / min per IP
 *
 * Production note: swap for Redis-backed Bucket4j on multi-instance deploys.
 */
@Configuration
@Slf4j
public class RateLimitConfig {

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilter() {
        FilterRegistrationBean<RateLimitFilter> bean = new FilterRegistrationBean<>();
        bean.setFilter(new RateLimitFilter());
        bean.addUrlPatterns("/api/*");
        bean.setOrder(1);
        return bean;
    }

    public static class RateLimitFilter implements Filter {

        private final Map<String, long[]> authCounters    = new ConcurrentHashMap<>();
        private final Map<String, long[]> predictCounters = new ConcurrentHashMap<>();

        private static final int  AUTH_LIMIT    = 10;
        private static final int  PREDICT_LIMIT = 30;
        private static final long WINDOW_MS     = 60_000L;

        @Override
        public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                throws IOException, ServletException {

            HttpServletRequest  request  = (HttpServletRequest)  req;
            HttpServletResponse response = (HttpServletResponse) res;

            String path = request.getRequestURI();
            String ip   = getClientIp(request);

            boolean blocked = false;
            if (path.startsWith("/api/auth/")) {
                blocked = isRateLimited(ip, authCounters, AUTH_LIMIT);
            } else if (path.startsWith("/api/stress/predict")) {
                blocked = isRateLimited(ip, predictCounters, PREDICT_LIMIT);
            }

            if (blocked) {
                log.warn("Rate limit hit: ip={} path={}", ip, path);
                response.setStatus(429);
                response.setContentType("application/json");
                response.getWriter().write(
                        "{\"success\":false,\"message\":\"Too many requests. Please wait a moment.\"}");
                return;
            }
            chain.doFilter(req, res);
        }

        private boolean isRateLimited(String ip, Map<String, long[]> counters, int limit) {
            long now = System.currentTimeMillis();
            counters.compute(ip, (k, v) -> {
                if (v == null || now - v[1] > WINDOW_MS) return new long[]{1, now};
                v[0]++;
                return v;
            });
            long[] entry = counters.get(ip);
            return entry != null && entry[0] > limit;
        }

        private String getClientIp(HttpServletRequest req) {
            String xff = req.getHeader("X-Forwarded-For");
            return (xff != null && !xff.isBlank()) ? xff.split(",")[0].trim() : req.getRemoteAddr();
        }
    }
}

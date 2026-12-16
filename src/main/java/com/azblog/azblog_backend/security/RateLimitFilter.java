package com.azblog.azblog_backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight, bounded in-memory per-IP token-bucket rate limiter.
 * Runs inside the SecurityFilterChain before UsernamePasswordAuthenticationFilter
 * so login floods are rejected before BCrypt password verification runs.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final long IDLE_EVICT_NANOS = TimeUnit.MINUTES.toNanos(5);

    private final RateLimitProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(RateLimitProperties properties) {
        this(properties, Clock.systemUTC());
    }

    RateLimitFilter(RateLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!properties.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        BucketSpec spec = classify(request);
        if (spec == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = resolveClientIp(request);
        String key = spec.name() + "|" + clientIp;
        long nowNanos = clock.millis() * 1_000_000L;

        evictIfOversized(nowNanos);

        TokenBucket bucket = buckets.computeIfAbsent(key, k -> new TokenBucket(spec.limitPerMinute(), nowNanos));
        ConsumptionResult result = bucket.tryConsume(nowNanos);

        response.setHeader("X-RateLimit-Limit", String.valueOf(spec.limitPerMinute()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(result.remaining()));

        if (!result.allowed()) {
            long retryAfterSeconds = Math.max(1L, result.retryAfterSeconds());
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());

            String path = request.getRequestURI();
            String xhr = request.getHeader("X-Requested-With");
            if ((path != null && path.startsWith("/api/")) || "XMLHttpRequest".equalsIgnoreCase(xhr)) {
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.getWriter().write("{\"error\":\"Too many requests\",\"retryAfterSeconds\":" + retryAfterSeconds + "}");
            } else {
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("Çox sayda sorğu göndərildi. Zəhmət olmasa " + retryAfterSeconds + " saniyə sonra yenidən cəhd edin.");
            }
            log.warn("Rate limit exceeded: bucket={}, ip={}, path={}", spec.name(), clientIp, path);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private BucketSpec classify(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return null;
        }
        if (path.startsWith("/css/")
                || path.startsWith("/js/")
                || path.startsWith("/images/")
                || path.equals("/favicon.svg")
                || path.equals("/robots.txt")
                || path.startsWith("/actuator/health")) {
            return null;
        }
        if ("POST".equalsIgnoreCase(request.getMethod()) && "/admin/login".equals(path)) {
            return new BucketSpec("login", properties.getLoginPerMinute());
        }
        if (path.startsWith("/api/")) {
            return new BucketSpec("api", properties.getSearchApiPerMinute());
        }
        if ("/".equals(path)) {
            String q = request.getParameter("q");
            if (q != null && !q.isBlank()) {
                return new BucketSpec("search", properties.getSearchApiPerMinute());
            }
        }
        if (path.startsWith("/media/")) {
            return new BucketSpec("media", properties.getMediaPerMinute());
        }
        return new BucketSpec("public", properties.getPublicPerMinute());
    }

    /**
     * With server.forward-headers-strategy=framework, Tomcat/Spring already resolves
     * request.getRemoteAddr() safely from trusted reverse-proxy headers (Heroku/Caddy).
     */
    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr == null || remoteAddr.isBlank()) ? "unknown" : remoteAddr;
    }

    private void evictIfOversized(long nowNanos) {
        int maxKeys = properties.getMaxTrackedKeys();
        if (buckets.size() <= maxKeys) {
            return;
        }
        Iterator<Map.Entry<String, TokenBucket>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, TokenBucket> entry = it.next();
            if (nowNanos - entry.getValue().lastSeenNanos() > IDLE_EVICT_NANOS) {
                it.remove();
            }
        }
        // Hard cap under distributed IP flood so heap remains strictly bounded
        if (buckets.size() > maxKeys) {
            buckets.clear();
        }
    }

    private record BucketSpec(String name, int limitPerMinute) {
    }

    private record ConsumptionResult(boolean allowed, int remaining, long retryAfterSeconds) {
    }

    private static final class TokenBucket {
        private final double capacity;
        private final double refillPerNano;
        private double tokens;
        private long lastRefillNanos;
        private volatile long lastSeenNanos;

        private TokenBucket(int limitPerMinute, long nowNanos) {
            this.capacity = limitPerMinute;
            this.refillPerNano = limitPerMinute / (double) TimeUnit.MINUTES.toNanos(1);
            this.tokens = limitPerMinute;
            this.lastRefillNanos = nowNanos;
            this.lastSeenNanos = nowNanos;
        }

        synchronized ConsumptionResult tryConsume(long nowNanos) {
            this.lastSeenNanos = nowNanos;
            if (nowNanos > lastRefillNanos) {
                double added = (nowNanos - lastRefillNanos) * refillPerNano;
                tokens = Math.min(capacity, tokens + added);
                lastRefillNanos = nowNanos;
            }
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return new ConsumptionResult(true, (int) Math.floor(tokens), 0L);
            }
            double missing = 1.0 - tokens;
            long waitSeconds = (long) Math.ceil((missing / refillPerNano) / 1_000_000_000.0);
            return new ConsumptionResult(false, 0, Math.max(1L, waitSeconds));
        }

        long lastSeenNanos() {
            return lastSeenNanos;
        }
    }
}

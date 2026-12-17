package com.azblog.azblog_backend.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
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
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight, bounded in-memory per-IP token-bucket rate limiter backed by Caffeine.
 * Runs inside the SecurityFilterChain before UsernamePasswordAuthenticationFilter
 * so login floods (form login and HTTP Basic) are rejected before BCrypt runs.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimitProperties properties;
    private final Clock clock;
    private final Cache<String, TokenBucket> buckets;

    public RateLimitFilter(RateLimitProperties properties) {
        this(properties, Clock.systemUTC());
    }

    RateLimitFilter(RateLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.buckets = Caffeine.newBuilder()
                .maximumSize(Math.max(1, properties.getMaxTrackedKeys()))
                .expireAfterAccess(Duration.ofMinutes(5))
                .ticker(() -> clock.millis() * 1_000_000L)
                .build();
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

        TokenBucket bucket = buckets.get(key, k -> new TokenBucket(spec.limitPerMinute(), nowNanos));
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

    long estimatedBucketCount() {
        buckets.cleanUp();
        return buckets.estimatedSize();
    }

    private BucketSpec classify(HttpServletRequest request) {
        // Any request carrying an Authorization header (e.g. HTTP Basic brute-force) shares the login bucket.
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && !authHeader.isBlank()) {
            return new BucketSpec("login", properties.getLoginPerMinute());
        }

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
     * Resolves the client IP after Spring/Tomcat forwarded-header handling (Heroku framework / Caddy native).
     */
    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr == null || remoteAddr.isBlank()) ? "unknown" : remoteAddr;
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

        private TokenBucket(int limitPerMinute, long nowNanos) {
            this.capacity = limitPerMinute;
            this.refillPerNano = limitPerMinute / (double) TimeUnit.MINUTES.toNanos(1);
            this.tokens = limitPerMinute;
            this.lastRefillNanos = nowNanos;
        }

        synchronized ConsumptionResult tryConsume(long nowNanos) {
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
    }
}

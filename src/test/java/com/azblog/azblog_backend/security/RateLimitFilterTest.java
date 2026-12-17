package com.azblog.azblog_backend.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class RateLimitFilterTest {

    @Test
    void loginEndpointThrottlesAfterLimitAndRecoversOverTime() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setLoginPerMinute(2);

        AtomicLong nowMillis = new AtomicLong(1_700_000_000_000L);
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(nowMillis.get());
            }
        };

        RateLimitFilter filter = new RateLimitFilter(props, mutableClock);
        FilterChain chain = mock(FilterChain.class);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/admin/login");
            req.setRemoteAddr("203.0.113.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(200);
        }

        // 3rd attempt from same IP -> 429 Too Many Requests
        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/admin/login");
        blockedReq.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, chain);
        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getHeader("Retry-After")).isNotBlank();
        assertThat(blockedRes.getHeader("X-RateLimit-Remaining")).isEqualTo("0");

        // Different IP is unaffected
        MockHttpServletRequest otherIpReq = new MockHttpServletRequest("POST", "/admin/login");
        otherIpReq.setRemoteAddr("203.0.113.99");
        MockHttpServletResponse otherIpRes = new MockHttpServletResponse();
        filter.doFilter(otherIpReq, otherIpRes, chain);
        assertThat(otherIpRes.getStatus()).isEqualTo(200);

        // Advance clock by 31 seconds -> 1 token refilled (2/min = 1 per 30s)
        nowMillis.addAndGet(31_000L);
        MockHttpServletRequest recoveredReq = new MockHttpServletRequest("POST", "/admin/login");
        recoveredReq.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse recoveredRes = new MockHttpServletResponse();
        filter.doFilter(recoveredReq, recoveredRes, chain);
        assertThat(recoveredRes.getStatus()).isEqualTo(200);

        verify(chain, times(4)).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void apiEndpointReturnsJson429AndStaticAssetsBypassLimiter() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setSearchApiPerMinute(1);

        RateLimitFilter filter = new RateLimitFilter(props, Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC));
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest firstApi = new MockHttpServletRequest("POST", "/api/posts/batch");
        firstApi.setRemoteAddr("198.51.100.5");
        MockHttpServletResponse firstRes = new MockHttpServletResponse();
        filter.doFilter(firstApi, firstRes, chain);
        assertThat(firstRes.getStatus()).isEqualTo(200);

        MockHttpServletRequest secondApi = new MockHttpServletRequest("POST", "/api/posts/batch");
        secondApi.setRemoteAddr("198.51.100.5");
        MockHttpServletResponse secondRes = new MockHttpServletResponse();
        filter.doFilter(secondApi, secondRes, chain);
        assertThat(secondRes.getStatus()).isEqualTo(429);
        assertThat(secondRes.getContentType()).contains("application/json");
        assertThat(secondRes.getContentAsString()).contains("Too many requests");

        // Static CSS and /actuator/health bypass rate limiting completely
        MockHttpServletRequest cssReq = new MockHttpServletRequest("GET", "/css/editorial.css");
        cssReq.setRemoteAddr("198.51.100.5");
        MockHttpServletResponse cssRes = new MockHttpServletResponse();
        filter.doFilter(cssReq, cssRes, chain);
        assertThat(cssRes.getStatus()).isEqualTo(200);
        assertThat(cssRes.getHeader("X-RateLimit-Limit")).isNull();
    }

    @Test
    void authorizationHeaderUsesStrictLoginBucketAcrossRoutes() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setLoginPerMinute(2);
        props.setPublicPerMinute(150);

        RateLimitFilter filter = new RateLimitFilter(props, Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC));
        FilterChain chain = mock(FilterChain.class);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/admin/triage");
            req.addHeader("Authorization", "Basic YWRtaW46d3Jvbmc=");
            req.setRemoteAddr("198.51.100.77");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(res.getHeader("X-RateLimit-Limit")).isEqualTo("2");
        }

        // 3rd Basic auth probe (even on a non-admin path) is throttled in the same login bucket
        MockHttpServletRequest blockedReq = new MockHttpServletRequest("GET", "/css/editorial.css");
        blockedReq.addHeader("Authorization", "Basic YWRtaW46d3Jvbmc=");
        blockedReq.setRemoteAddr("198.51.100.77");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, chain);
        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getHeader("Retry-After")).isNotBlank();
    }

    @Test
    void caffeineCacheBoundsEntriesWithoutWipingAllBucketsAndExpiresIdleKeys() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setLoginPerMinute(1);
        props.setMaxTrackedKeys(3);

        AtomicLong nowMillis = new AtomicLong(1_700_000_000_000L);
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(nowMillis.get());
            }
        };

        RateLimitFilter filter = new RateLimitFilter(props, mutableClock);
        FilterChain chain = mock(FilterChain.class);

        for (int i = 1; i <= 5; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/admin/login");
            req.setRemoteAddr("203.0.113." + i);
            filter.doFilter(req, new MockHttpServletResponse(), chain);
        }

        // Bounded at maxTrackedKeys (3), never wiped to 0
        assertThat(filter.estimatedBucketCount()).isBetween(1L, 3L);

        // After 5+ minutes of inactivity, idle keys expire cleanly
        nowMillis.addAndGet(301_000L);
        assertThat(filter.estimatedBucketCount()).isZero();
    }
}

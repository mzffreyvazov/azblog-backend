package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.HostingProperties;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class CanonicalHostRedirectFilterTest {

    private static CanonicalHostRedirectFilter filterFor(String publicBaseUrl) {
        return new CanonicalHostRedirectFilter(new HostingProperties(LocalDate.of(2015, 1, 1), publicBaseUrl));
    }

    @Test
    void redirectsHerokuHostWithPathAndQueryUsing301() throws Exception {
        CanonicalHostRedirectFilter filter = filterFor("https://azblog.org");
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/posts/42");
        req.setScheme("https");
        req.setServerName("azblog-9a8b7c6d5e4f.herokuapp.com");
        req.setQueryString("q=edebiyyat&page=2");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(301);
        assertThat(res.getHeader(HttpHeaders.LOCATION)).isEqualTo("https://azblog.org/posts/42?q=edebiyyat&page=2");
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void redirectsWwwAndPlainHttpToCanonicalHttps() throws Exception {
        CanonicalHostRedirectFilter filter = filterFor("https://azblog.org/");
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest wwwReq = new MockHttpServletRequest("GET", "/authors/eli-novruzov");
        wwwReq.setScheme("https");
        wwwReq.setServerName("www.azblog.org");
        MockHttpServletResponse wwwRes = new MockHttpServletResponse();

        filter.doFilter(wwwReq, wwwRes, chain);
        assertThat(wwwRes.getStatus()).isEqualTo(301);
        assertThat(wwwRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("https://azblog.org/authors/eli-novruzov");

        MockHttpServletRequest httpReq = new MockHttpServletRequest("HEAD", "/");
        httpReq.setScheme("http");
        httpReq.setServerName("azblog.org");
        MockHttpServletResponse httpRes = new MockHttpServletResponse();

        filter.doFilter(httpReq, httpRes, chain);
        assertThat(httpRes.getStatus()).isEqualTo(301);
        assertThat(httpRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("https://azblog.org/");

        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void uses308ForNonGetRequestsToPreserveMethod() throws Exception {
        CanonicalHostRedirectFilter filter = filterFor("https://azblog.org");
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/posts/batch");
        req.setScheme("https");
        req.setServerName("azblog-1234.herokuapp.com");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(308);
        assertThat(res.getHeader(HttpHeaders.LOCATION)).isEqualTo("https://azblog.org/api/posts/batch");
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void passesThroughCanonicalLocalhostHealthAndWellKnownRequests() throws Exception {
        CanonicalHostRedirectFilter filter = filterFor("https://azblog.org");
        FilterChain chain = mock(FilterChain.class);

        // Already canonical
        MockHttpServletRequest canonicalReq = new MockHttpServletRequest("GET", "/posts/42");
        canonicalReq.setScheme("https");
        canonicalReq.setServerName("AZBLOG.ORG");
        MockHttpServletResponse canonicalRes = new MockHttpServletResponse();
        filter.doFilter(canonicalReq, canonicalRes, chain);
        assertThat(canonicalRes.getStatus()).isEqualTo(200);

        // Localhost untouched
        MockHttpServletRequest localReq = new MockHttpServletRequest("GET", "/");
        localReq.setScheme("http");
        localReq.setServerName("localhost");
        MockHttpServletResponse localRes = new MockHttpServletResponse();
        filter.doFilter(localReq, localRes, chain);
        assertThat(localRes.getStatus()).isEqualTo(200);

        // Health probe on Heroku host untouched
        MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/actuator/health");
        healthReq.setScheme("http");
        healthReq.setServerName("azblog-1234.herokuapp.com");
        MockHttpServletResponse healthRes = new MockHttpServletResponse();
        filter.doFilter(healthReq, healthRes, chain);
        assertThat(healthRes.getStatus()).isEqualTo(200);

        // ACME challenge path untouched
        MockHttpServletRequest acmeReq = new MockHttpServletRequest("GET", "/.well-known/acme-challenge/token123");
        acmeReq.setScheme("http");
        acmeReq.setServerName("azblog.org");
        MockHttpServletResponse acmeRes = new MockHttpServletResponse();
        filter.doFilter(acmeReq, acmeRes, chain);
        assertThat(acmeRes.getStatus()).isEqualTo(200);

        verify(chain, org.mockito.Mockito.times(4)).doFilter(any(), any());
    }

    @Test
    void disabledWhenPublicBaseUrlIsBlankAndAvoidsLoopWhenCanonicalIsHeroku() throws Exception {
        FilterChain chain = mock(FilterChain.class);

        CanonicalHostRedirectFilter disabled = filterFor("");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        req.setScheme("https");
        req.setServerName("azblog-1234.herokuapp.com");
        MockHttpServletResponse res = new MockHttpServletResponse();
        disabled.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(200);

        // No redirect loop if canonical base URL itself is a Heroku URL
        CanonicalHostRedirectFilter herokuCanonical = filterFor("https://azblog-staging.herokuapp.com");
        MockHttpServletRequest stagingReq = new MockHttpServletRequest("GET", "/");
        stagingReq.setScheme("https");
        stagingReq.setServerName("azblog-staging.herokuapp.com");
        MockHttpServletResponse stagingRes = new MockHttpServletResponse();
        herokuCanonical.doFilter(stagingReq, stagingRes, chain);
        assertThat(stagingRes.getStatus()).isEqualTo(200);

        verify(chain, org.mockito.Mockito.times(2)).doFilter(any(), any());
    }

    @Test
    void runsAfterForwardedHeaderFilterAndBeforeSecurityFilterChain() {
        Order order = CanonicalHostRedirectFilter.class.getAnnotation(Order.class);
        assertThat(order).isNotNull();
        assertThat(order.value()).isGreaterThan(Ordered.HIGHEST_PRECEDENCE);
        assertThat(order.value()).isLessThan(-100);
    }
}

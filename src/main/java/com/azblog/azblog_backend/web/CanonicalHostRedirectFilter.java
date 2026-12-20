package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.HostingProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

/**
 * Permanently redirects non-canonical Heroku, alternate www/apex, and plain-HTTP requests
 * to the configured {@code azblog.hosting.public-base-url} origin.
 *
 * <p>Runs after Spring's {@code ForwardedHeaderFilter} ({@link Ordered#HIGHEST_PRECEDENCE})
 * so {@code X-Forwarded-Proto} and {@code X-Forwarded-Host} from Heroku/Caddy are already applied,
 * and before Spring Security so redirects happen cleanly without touching session cookies.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CanonicalHostRedirectFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CanonicalHostRedirectFilter.class);
    private static final String HEROKU_SUFFIX = ".herokuapp.com";

    private final CanonicalTarget canonicalTarget;

    @Autowired
    public CanonicalHostRedirectFilter(ObjectProvider<HostingProperties> hostingPropertiesProvider) {
        this(hostingPropertiesProvider.getIfAvailable(HostingProperties::defaults));
    }

    public CanonicalHostRedirectFilter(HostingProperties hostingProperties) {
        this.canonicalTarget = parseTarget(hostingProperties != null ? hostingProperties.publicBaseUrl() : "");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (canonicalTarget == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        if (isExemptPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        String host = normalizeHost(request.getServerName());
        if (host.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        String scheme = request.getScheme() != null
                ? request.getScheme().trim().toLowerCase(Locale.ROOT)
                : "http";

        boolean isCanonicalHost = host.equals(canonicalTarget.host());
        boolean isCanonicalScheme = scheme.equals(canonicalTarget.scheme());
        if (isCanonicalHost && isCanonicalScheme) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean shouldRedirect = host.endsWith(HEROKU_SUFFIX)
                || host.equals(canonicalTarget.alternateWwwHost())
                || (isCanonicalHost && !isCanonicalScheme);

        if (!shouldRedirect) {
            filterChain.doFilter(request, response);
            return;
        }

        String location = buildRedirectLocation(path, request.getQueryString());
        String method = request.getMethod();
        boolean isGetOrHead = HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method);
        int status = isGetOrHead
                ? HttpStatus.MOVED_PERMANENTLY.value()
                : HttpStatus.PERMANENT_REDIRECT.value();

        response.setStatus(status);
        response.setHeader(HttpHeaders.LOCATION, location);
    }

    private boolean isExemptPath(String path) {
        if (path == null) {
            return false;
        }
        return path.equals("/actuator/health")
                || path.startsWith("/actuator/health/")
                || path.startsWith("/.well-known/");
    }

    private String buildRedirectLocation(String path, String queryString) {
        String safePath = (path == null || path.isEmpty()) ? "/" : path;
        if (!safePath.startsWith("/")) {
            safePath = "/" + safePath;
        }
        StringBuilder sb = new StringBuilder(canonicalTarget.origin()).append(safePath);
        if (queryString != null && !queryString.isEmpty()) {
            sb.append('?').append(queryString);
        }
        return sb.toString().replace("\r", "").replace("\n", "");
    }

    private static CanonicalTarget parseTarget(String rawBaseUrl) {
        if (rawBaseUrl == null || rawBaseUrl.isBlank()) {
            return null;
        }
        String trimmed = rawBaseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return null;
        }

        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            String host = normalizeHost(uri.getHost());
            if ((!"http".equals(scheme) && !"https".equals(scheme)) || host.isEmpty()) {
                log.warn("Ignoring invalid azblog.hosting.public-base-url for canonical redirects: {}", rawBaseUrl);
                return null;
            }

            int port = uri.getPort();
            boolean nonDefaultPort = port > 0
                    && !(("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443));
            String origin = nonDefaultPort
                    ? scheme + "://" + host + ":" + port
                    : scheme + "://" + host;

            String alternateWwwHost = (host.startsWith("www.") && host.length() > 4)
                    ? host.substring(4)
                    : "www." + host;

            return new CanonicalTarget(scheme, host, alternateWwwHost, origin);
        } catch (IllegalArgumentException ex) {
            log.warn("Ignoring malformed azblog.hosting.public-base-url for canonical redirects: {}", rawBaseUrl);
            return null;
        }
    }

    private static String normalizeHost(String rawHost) {
        if (rawHost == null) {
            return "";
        }
        String host = rawHost.trim().toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        return host;
    }

    private record CanonicalTarget(String scheme, String host, String alternateWwwHost, String origin) {
    }
}

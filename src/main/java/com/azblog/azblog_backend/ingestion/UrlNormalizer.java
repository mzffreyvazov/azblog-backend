package com.azblog.azblog_backend.ingestion;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Normalizes URLs for canonical deduplication across HTTP/HTTPS and tracking parameters.
 */
public final class UrlNormalizer {

    private static final Set<String> TRACKING_PARAMS = Set.of(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "fbclid", "gclid", "mc_cid", "mc_eid"
    );

    private UrlNormalizer() {
    }

    public static String normalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return rawUrl;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "https";
            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : null;
            if (host == null) {
                return rawUrl.trim();
            }
            int port = uri.getPort();
            if (("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443)) {
                port = -1;
            }
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            String query = filterQuery(uri.getRawQuery());
            URI normalized = new URI(scheme, uri.getRawUserInfo(), host, port, path, query, null);
            return normalized.toString();
        } catch (Exception e) {
            return rawUrl.trim();
        }
    }

    public static String normalizeForBlog(String rawUrl, String blogBaseUrl) {
        String normalized = normalize(rawUrl);
        if (normalized == null || blogBaseUrl == null || blogBaseUrl.isBlank()) {
            return normalized;
        }
        try {
            URI base = URI.create(blogBaseUrl.trim());
            URI target = URI.create(normalized);
            String baseScheme = base.getScheme();
            if (baseScheme != null && target.getHost() != null
                    && base.getHost() != null
                    && target.getHost().equalsIgnoreCase(base.getHost())) {
                return new URI(
                        baseScheme.toLowerCase(Locale.ROOT),
                        target.getRawUserInfo(),
                        target.getHost(),
                        target.getPort(),
                        target.getRawPath(),
                        target.getRawQuery(),
                        null
                ).toString();
            }
            return normalized;
        } catch (Exception e) {
            return normalized;
        }
    }

    public static String extractHost(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            if (uri.getHost() != null) {
                return uri.getHost().toLowerCase(Locale.ROOT);
            }
        } catch (Exception ignored) {
        }
        return rawUrl.trim()
                .replaceFirst("^https?://", "")
                .replaceFirst("/.*$", "")
                .toLowerCase(Locale.ROOT);
    }

    private static String filterQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return null;
        }
        List<String> kept = new ArrayList<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = (eq >= 0 ? pair.substring(0, eq) : pair).toLowerCase(Locale.ROOT);
            if (!TRACKING_PARAMS.contains(key)) {
                kept.add(pair);
            }
        }
        return kept.isEmpty() ? null : String.join("&", kept);
    }
}

package com.azblog.azblog_backend.ingestion;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Normalizes URLs for canonical deduplication across HTTP/HTTPS, Blogspot ccTLDs, and tracking parameters.
 */
public final class UrlNormalizer {

    private static final Set<String> TRACKING_PARAMS = Set.of(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "fbclid", "gclid", "mc_cid", "mc_eid"
    );

    private static final Pattern BLOGSPOT_CCTLD = Pattern.compile(
            "\\.blogspot\\.[a-z]{2,3}(?:\\.[a-z]{2})?$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern NON_ALNUM_UNICODE = Pattern.compile("[^\\p{L}\\p{Nd}]+");

    private UrlNormalizer() {
    }

    public static String normalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return rawUrl;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "https";
            String host = uri.getHost() != null ? canonicalizeHost(uri.getHost()) : null;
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
            String baseHost = base.getHost() != null ? canonicalizeHost(base.getHost()) : null;
            String targetHost = target.getHost() != null ? canonicalizeHost(target.getHost()) : null;
            if (baseScheme != null && targetHost != null && baseHost != null
                    && stripWww(targetHost).equalsIgnoreCase(stripWww(baseHost))) {
                return new URI(
                        baseScheme.toLowerCase(Locale.ROOT),
                        target.getRawUserInfo(),
                        baseHost,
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

    public static String dedupKey(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String normalized = normalize(rawUrl);
        try {
            URI uri = URI.create(normalized);
            String host = uri.getHost() != null ? stripWww(canonicalizeHost(uri.getHost())) : "";
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            } else if (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            String query = uri.getRawQuery();
            return host + path + (query != null && !query.isBlank() ? "?" + query : "");
        } catch (Exception e) {
            return normalized.toLowerCase(Locale.ROOT);
        }
    }

    public static String titleDateKey(String title, OffsetDateTime publishedAt) {
        if (title == null || title.isBlank() || publishedAt == null) {
            return null;
        }
        String normTitle = NON_ALNUM_UNICODE.matcher(title.toLowerCase(Locale.ROOT)).replaceAll("");
        if (normTitle.isBlank()) {
            return null;
        }
        return normTitle + "|" + publishedAt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
    }

    public static String canonicalizeHost(String host) {
        if (host == null || host.isBlank()) {
            return "";
        }
        String lower = host.trim().toLowerCase(Locale.ROOT);
        return BLOGSPOT_CCTLD.matcher(lower).replaceFirst(".blogspot.com");
    }

    private static String stripWww(String host) {
        if (host == null) {
            return "";
        }
        return host.startsWith("www.") ? host.substring(4) : host;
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

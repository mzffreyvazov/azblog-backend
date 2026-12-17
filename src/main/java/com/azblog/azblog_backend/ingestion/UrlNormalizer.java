package com.azblog.azblog_backend.ingestion;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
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
    private static final Pattern DOUBLE_ENCODED_HEX = Pattern.compile("%25([0-9A-Fa-f]{2})");

    private UrlNormalizer() {
    }

    public static boolean isHttpUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return false;
        }
        String trimmed = rawUrl.trim();
        if (hasControlChars(trimmed)) {
            return false;
        }
        try {
            URI uri = parseLenientUri(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null
                    && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && host != null
                    && !host.isBlank();
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isSafeLocalPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return false;
        }
        String trimmed = rawPath.trim();
        return !hasControlChars(trimmed) && trimmed.startsWith("/") && !trimmed.startsWith("//");
    }

    /**
     * Validates that {@code rawUrl} uses {@code http} or {@code https} with a non-blank host
     * and returns an ASCII-safe percent-encoded form suitable for HTTP redirects/clients.
     */
    public static String toSafeAsciiHttpUrl(String rawUrl) {
        if (!isHttpUrl(rawUrl)) {
            return null;
        }
        String trimmed = rawUrl.trim();
        try {
            URI parsed = new URI(trimmed);
            String ascii = parsed.toASCIIString();
            URI validated = URI.create(ascii);
            if (isValidHttpUri(validated)) {
                return ascii;
            }
        } catch (Exception ignored) {
        }
        StringBuilder sb = new StringBuilder(trimmed.length() + 16);
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '"' || c == '<' || c == '>' || c == '\\'
                    || c == '^' || c == '`' || c == '{' || c == '|' || c == '}') {
                byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    sb.append(String.format("%%%02X", b & 0xFF));
                }
            } else {
                sb.append(c);
            }
        }
        try {
            URI encoded = URI.create(sb.toString());
            return isValidHttpUri(encoded) ? encoded.toASCIIString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isValidHttpUri(URI uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        return scheme != null
                && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                && host != null
                && !host.isBlank();
    }

    private static boolean hasControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x1F || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    public static String normalize(String rawUrl) {
        if (!isHttpUrl(rawUrl)) {
            return null;
        }
        try {
            URI uri = parseLenientUri(rawUrl.trim());
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = canonicalizeHost(uri.getHost());
            if (host.isEmpty()) {
                return null;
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
            return assembleUri(scheme, uri.getRawUserInfo(), host, port, path, query);
        } catch (Exception e) {
            return null;
        }
    }

    public static String normalizeForBlog(String rawUrl, String blogBaseUrl) {
        String normalized = normalize(rawUrl);
        if (normalized == null || blogBaseUrl == null || blogBaseUrl.isBlank()) {
            return normalized;
        }
        try {
            URI base = parseLenientUri(blogBaseUrl.trim());
            URI target = parseLenientUri(normalized);
            String baseScheme = base.getScheme();
            String baseHost = base.getHost() != null ? canonicalizeHost(base.getHost()) : null;
            String targetHost = target.getHost() != null ? canonicalizeHost(target.getHost()) : null;
            if (baseScheme != null && targetHost != null && baseHost != null
                    && stripWww(targetHost).equalsIgnoreCase(stripWww(baseHost))) {
                String scheme = baseScheme.toLowerCase(Locale.ROOT);
                int port = target.getPort();
                if (("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443)) {
                    port = -1;
                }
                return assembleUri(
                        scheme,
                        target.getRawUserInfo(),
                        baseHost,
                        port,
                        target.getRawPath(),
                        target.getRawQuery()
                );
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
        if (normalized == null || normalized.isBlank()) {
            return "";
        }
        try {
            URI uri = parseLenientUri(normalized);
            String host = uri.getHost() != null ? stripWww(canonicalizeHost(uri.getHost())) : "";
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            } else {
                path = decodePathForKey(path);
                if (path.length() > 1 && path.endsWith("/")) {
                    path = path.substring(0, path.length() - 1);
                }
            }
            String query = uri.getRawQuery();
            return host + path + (query != null && !query.isBlank() ? "?" + query : "");
        } catch (Exception e) {
            return normalized.toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Builds a URI string directly from already-encoded components so Java's multi-arg
     * {@link URI} constructor never double-encodes existing {@code %XX} escape sequences.
     */
    private static String assembleUri(String scheme, String rawUserInfo, String host, int port,
                                      String rawPath, String rawQuery) {
        StringBuilder sb = new StringBuilder();
        sb.append(scheme).append("://");
        if (rawUserInfo != null && !rawUserInfo.isEmpty()) {
            sb.append(rawUserInfo).append('@');
        }
        sb.append(host);
        if (port >= 0) {
            sb.append(':').append(port);
        }
        if (rawPath == null || rawPath.isEmpty()) {
            sb.append('/');
        } else {
            if (!rawPath.startsWith("/")) {
                sb.append('/');
            }
            sb.append(rawPath);
        }
        if (rawQuery != null && !rawQuery.isBlank()) {
            sb.append('?').append(rawQuery);
        }
        return sb.toString();
    }

    private static URI parseLenientUri(String url) {
        try {
            return URI.create(url);
        } catch (IllegalArgumentException e) {
            return URI.create(url.replace(" ", "%20"));
        }
    }

    private static String decodePathForKey(String rawPath) {
        String collapsed = rawPath;
        for (int i = 0; i < 3; i++) {
            Matcher m = DOUBLE_ENCODED_HEX.matcher(collapsed);
            String next = m.replaceAll("%$1");
            if (next.equals(collapsed)) {
                break;
            }
            collapsed = next;
        }
        try {
            // Preserve literal '+' characters (URLDecoder treats '+' as space for query strings)
            return URLDecoder.decode(collapsed.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return collapsed;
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

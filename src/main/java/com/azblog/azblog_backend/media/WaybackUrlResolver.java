package com.azblog.azblog_backend.media;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Helpers for converting between original asset URLs and Internet Archive Wayback {@code im_} image URLs.
 */
public final class WaybackUrlResolver {

    private static final Pattern WAYBACK_PREFIX = Pattern.compile(
            "^https?://web\\.archive\\.org/web/(\\d{1,14}[a-z_]*)?/(https?://.+)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern WAYBACK_PROTOCOL_RELATIVE = Pattern.compile(
            "^https?://web\\.archive\\.org/web/(\\d{1,14}[a-z_]*)?/(//.+)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern PHOTON_PROXY = Pattern.compile(
            "^https?://i[0-3]\\.wp\\.com/(.+)$",
            Pattern.CASE_INSENSITIVE
    );

    private WaybackUrlResolver() {
    }

    public static String stripWaybackPrefix(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String trimmed = url.trim();
        Matcher matcher = WAYBACK_PREFIX.matcher(trimmed);
        if (matcher.matches()) {
            return matcher.group(2);
        }
        Matcher relMatcher = WAYBACK_PROTOCOL_RELATIVE.matcher(trimmed);
        if (relMatcher.matches()) {
            return "https:" + relMatcher.group(2);
        }
        return trimmed;
    }

    /**
     * Unwraps WordPress Jetpack Photon proxy URLs ({@code https://i2.wp.com/host/path?ssl=1})
     * back to the direct origin URL.
     */
    public static String unwrapPhotonProxy(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String clean = stripWaybackPrefix(url).trim();
        Matcher matcher = PHOTON_PROXY.matcher(clean);
        if (matcher.matches()) {
            String inner = matcher.group(1);
            if (!inner.startsWith("http://") && !inner.startsWith("https://")) {
                return "https://" + inner;
            }
            return inner;
        }
        return clean;
    }

    /**
     * Removes query parameters and fragments from a URL so Wayback CDX can match any archived variant.
     */
    public static String stripQueryString(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        int q = url.indexOf('?');
        int hash = url.indexOf('#');
        int cut = -1;
        if (q >= 0 && hash >= 0) {
            cut = Math.min(q, hash);
        } else if (q >= 0) {
            cut = q;
        } else if (hash >= 0) {
            cut = hash;
        }
        return cut >= 0 ? url.substring(0, cut) : url;
    }

    /**
     * Returns candidate image URLs in priority order (original, Photon-unwrapped,
     * query-stripped, and http/https scheme-toggled) for Wayback lookup.
     */
    public static List<String> buildImageUrlVariants(String originalUrl) {
        if (originalUrl == null || originalUrl.isBlank()) {
            return List.of();
        }
        String clean = stripWaybackPrefix(originalUrl).trim();
        String unwrapped = unwrapPhotonProxy(clean);
        String cleanNoQuery = stripQueryString(clean);
        String unwrappedNoQuery = stripQueryString(unwrapped);

        Set<String> ordered = new LinkedHashSet<>();
        ordered.add(clean);
        if (!unwrapped.equals(clean)) {
            ordered.add(unwrapped);
        }
        if (!cleanNoQuery.equals(clean)) {
            ordered.add(cleanNoQuery);
        }
        if (!unwrappedNoQuery.equals(clean) && !unwrappedNoQuery.equals(unwrapped)) {
            ordered.add(unwrappedNoQuery);
        }
        if (unwrappedNoQuery.startsWith("https://")) {
            ordered.add("http://" + unwrappedNoQuery.substring("https://".length()));
        } else if (unwrappedNoQuery.startsWith("http://")) {
            ordered.add("https://" + unwrappedNoQuery.substring("http://".length()));
        }
        return new ArrayList<>(ordered);
    }

    public static String toWaybackImageUrl(String originalUrl, String waybackTimestamp) {
        if (originalUrl == null || originalUrl.isBlank()) {
            return null;
        }
        String cleanOriginal = stripWaybackPrefix(originalUrl);
        String ts = (waybackTimestamp != null && !waybackTimestamp.isBlank())
                ? waybackTimestamp.trim()
                : "2";
        return "https://web.archive.org/web/" + ts + "im_/" + cleanOriginal;
    }
}

package com.azblog.azblog_backend.media;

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

package com.azblog.azblog_backend.media;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strictly-validated video embed descriptor for YouTube, Vimeo, and Dailymotion.
 * <p>
 * Stored in {@code archived_bodies.body_markdown} as plain, portable directives
 * ({@code ::video[youtube](VIDEO_ID)}) and expanded into safe, privacy-friendly
 * responsive players only AFTER HTML sanitization in {@code MarkdownRendererService}.
 */
public record VideoEmbed(Provider provider, String videoId) {

    public enum Provider {
        YOUTUBE("youtube", "YouTube", "YouTube-da aç ↗"),
        VIMEO("vimeo", "Vimeo", "Vimeo-da aç ↗"),
        DAILYMOTION("dailymotion", "Dailymotion", "Dailymotion-da aç ↗");

        private final String key;
        private final String displayName;
        private final String externalLabelAz;

        Provider(String key, String displayName, String externalLabelAz) {
            this.key = key;
            this.displayName = displayName;
            this.externalLabelAz = externalLabelAz;
        }

        public String key() {
            return key;
        }

        public String displayName() {
            return displayName;
        }

        public String externalLabelAz() {
            return externalLabelAz;
        }

        public static Optional<Provider> fromKey(String key) {
            if (key == null) {
                return Optional.empty();
            }
            return switch (key.trim().toLowerCase(Locale.ROOT)) {
                case "youtube" -> Optional.of(YOUTUBE);
                case "vimeo" -> Optional.of(VIMEO);
                case "dailymotion" -> Optional.of(DAILYMOTION);
                default -> Optional.empty();
            };
        }
    }

    private static final Pattern YOUTUBE_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern VIMEO_ID = Pattern.compile("^[0-9]{5,12}$");
    private static final Pattern DAILYMOTION_ID = Pattern.compile("^[A-Za-z0-9]{5,12}$");

    private static final Pattern DIRECTIVE_EXACT = Pattern.compile(
            "^::video\\[(youtube|vimeo|dailymotion)]\\(([A-Za-z0-9_-]{5,12})\\)$"
    );
    private static final Pattern DIRECTIVE_FIND = Pattern.compile(
            "::video\\[(youtube|vimeo|dailymotion)]\\(([A-Za-z0-9_-]{5,12})\\)"
    );

    public String toDirective() {
        return "::video[" + provider.key() + "](" + videoId + ")";
    }

    public String watchUrl() {
        return switch (provider) {
            case YOUTUBE -> "https://www.youtube.com/watch?v=" + videoId;
            case VIMEO -> "https://vimeo.com/" + videoId;
            case DAILYMOTION -> "https://www.dailymotion.com/video/" + videoId;
        };
    }

    public String embedUrl(boolean autoplay) {
        return switch (provider) {
            case YOUTUBE -> "https://www.youtube-nocookie.com/embed/" + videoId
                    + (autoplay ? "?rel=0&autoplay=1" : "?rel=0");
            case VIMEO -> "https://player.vimeo.com/video/" + videoId + "?dnt=1";
            case DAILYMOTION -> "https://www.dailymotion.com/embed/video/" + videoId;
        };
    }

    public String thumbnailUrl() {
        return switch (provider) {
            case YOUTUBE -> "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
            case VIMEO, DAILYMOTION -> null;
        };
    }

    public static Optional<VideoEmbed> parseDirective(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        Matcher m = DIRECTIVE_EXACT.matcher(text.trim());
        if (!m.matches()) {
            return Optional.empty();
        }
        Optional<Provider> provider = Provider.fromKey(m.group(1));
        String id = m.group(2);
        if (provider.isEmpty() || !isValidId(provider.get(), id)) {
            return Optional.empty();
        }
        return Optional.of(new VideoEmbed(provider.get(), id));
    }

    public static int countInMarkdown(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return 0;
        }
        Matcher m = DIRECTIVE_FIND.matcher(markdown);
        int count = 0;
        while (m.find()) {
            Optional<Provider> provider = Provider.fromKey(m.group(1));
            if (provider.isPresent() && isValidId(provider.get(), m.group(2))) {
                count++;
            }
        }
        return count;
    }

    public static Optional<VideoEmbed> findFirstInMarkdown(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return Optional.empty();
        }
        Matcher m = DIRECTIVE_FIND.matcher(markdown);
        while (m.find()) {
            Optional<Provider> provider = Provider.fromKey(m.group(1));
            String id = m.group(2);
            if (provider.isPresent() && isValidId(provider.get(), id)) {
                return Optional.of(new VideoEmbed(provider.get(), id));
            }
        }
        return Optional.empty();
    }

    public static String stripDirectives(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return DIRECTIVE_FIND.matcher(text).replaceAll(" ");
    }

    public static boolean isValidId(Provider provider, String id) {
        if (provider == null || id == null || id.isBlank()) {
            return false;
        }
        return switch (provider) {
            case YOUTUBE -> YOUTUBE_ID.matcher(id).matches();
            case VIMEO -> VIMEO_ID.matcher(id).matches();
            case DAILYMOTION -> DAILYMOTION_ID.matcher(id).matches();
        };
    }

    /**
     * Parses a modern or legacy embed/watch URL (including Wayback-wrapped URLs) into a {@link VideoEmbed}.
     */
    public static Optional<VideoEmbed> parseUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Optional.empty();
        }
        String cleaned = WaybackUrlResolver.stripWaybackPrefix(rawUrl.trim());
        if (cleaned == null || cleaned.isBlank()) {
            return Optional.empty();
        }
        if (cleaned.startsWith("//")) {
            cleaned = "https:" + cleaned;
        }
        // Handle Wayback-stripped URLs missing scheme (e.g. "www.youtube.com/v/...")
        if (!cleaned.regionMatches(true, 0, "http://", 0, 7)
                && !cleaned.regionMatches(true, 0, "https://", 0, 8)) {
            if (cleaned.contains("youtube") || cleaned.contains("youtu.be")
                    || cleaned.contains("vimeo.com") || cleaned.contains("dailymotion.com")
                    || cleaned.contains("dai.ly")) {
                cleaned = "https://" + cleaned;
            } else {
                return Optional.empty();
            }
        }

        URI uri;
        try {
            uri = URI.create(cleaned.replace(" ", "%20"));
        } catch (Exception e) {
            return Optional.empty();
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return Optional.empty();
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        } else if (host.startsWith("m.")) {
            host = host.substring(2);
        }

        String path = uri.getPath() != null ? uri.getPath() : "";
        String query = uri.getRawQuery() != null ? uri.getRawQuery() : "";

        // YouTube
        if (host.equals("youtu.be")) {
            String candidate = firstPathSegment(path);
            return buildIfValid(Provider.YOUTUBE, candidate);
        }
        if (host.equals("youtube.com") || host.equals("youtube-nocookie.com")
                || host.equals("youtube.googleapis.com")) {
            String[] segments = splitPath(path);
            if (segments.length >= 2 && (segments[0].equals("embed")
                    || segments[0].equals("v")
                    || segments[0].equals("shorts")
                    || segments[0].equals("live")
                    || segments[0].equals("e"))) {
                // Legacy Flash URLs sometimes look like /v/ID&hl=en&fs=1
                String rawId = stripAmpersandSuffix(segments[1]);
                return buildIfValid(Provider.YOUTUBE, rawId);
            }
            if (segments.length >= 1 && segments[0].equals("watch")) {
                String v = extractQueryParam(query, "v");
                return buildIfValid(Provider.YOUTUBE, v);
            }
            // Fallback: ?v=... on other youtube paths (e.g., attribution_link)
            String v = extractQueryParam(query, "v");
            if (v != null) {
                return buildIfValid(Provider.YOUTUBE, v);
            }
            return Optional.empty();
        }

        // Vimeo
        if (host.equals("player.vimeo.com")) {
            String[] segments = splitPath(path);
            if (segments.length >= 2 && segments[0].equals("video")) {
                return buildIfValid(Provider.VIMEO, segments[1]);
            }
            return Optional.empty();
        }
        if (host.equals("vimeo.com")) {
            String[] segments = splitPath(path);
            if (segments.length >= 1 && segments[0].equalsIgnoreCase("moogaloop.swf")) {
                String clipId = extractQueryParam(query, "clip_id");
                return buildIfValid(Provider.VIMEO, clipId);
            }
            if (segments.length == 1) {
                return buildIfValid(Provider.VIMEO, segments[0]);
            }
            if (segments.length >= 3 && (segments[0].equals("channels") || segments[0].equals("groups"))) {
                return buildIfValid(Provider.VIMEO, segments[segments.length - 1]);
            }
            if (segments.length >= 2 && segments[0].equals("video")) {
                return buildIfValid(Provider.VIMEO, segments[1]);
            }
            return Optional.empty();
        }

        // Dailymotion
        if (host.equals("dai.ly")) {
            return buildIfValid(Provider.DAILYMOTION, firstPathSegment(path));
        }
        if (host.equals("dailymotion.com") || host.equals("geo.dailymotion.com")) {
            String[] segments = splitPath(path);
            if (segments.length >= 3 && (segments[0].equals("embed") || segments[0].equals("swf"))
                    && segments[1].equals("video")) {
                return buildIfValid(Provider.DAILYMOTION, stripDailymotionSlug(segments[2]));
            }
            if (segments.length >= 2 && (segments[0].equals("video") || segments[0].equals("swf"))) {
                return buildIfValid(Provider.DAILYMOTION, stripDailymotionSlug(segments[1]));
            }
            String videoParam = extractQueryParam(query, "video");
            if (videoParam != null) {
                return buildIfValid(Provider.DAILYMOTION, stripDailymotionSlug(videoParam));
            }
        }

        return Optional.empty();
    }

    private static Optional<VideoEmbed> buildIfValid(Provider provider, String candidate) {
        if (candidate == null) {
            return Optional.empty();
        }
        String trimmed = candidate.trim();
        return isValidId(provider, trimmed)
                ? Optional.of(new VideoEmbed(provider, trimmed))
                : Optional.empty();
    }

    private static String stripAmpersandSuffix(String segment) {
        if (segment == null) {
            return null;
        }
        int amp = segment.indexOf('&');
        return amp >= 0 ? segment.substring(0, amp) : segment;
    }

    private static String stripDailymotionSlug(String segment) {
        if (segment == null) {
            return null;
        }
        int underscore = segment.indexOf('_');
        return underscore >= 0 ? segment.substring(0, underscore) : segment;
    }

    private static String firstPathSegment(String path) {
        String[] segments = splitPath(path);
        return segments.length > 0 ? stripAmpersandSuffix(segments[0]) : null;
    }

    private static String[] splitPath(String path) {
        if (path == null || path.isBlank()) {
            return new String[0];
        }
        String trimmed = path.replaceAll("^/+|/+$", "");
        if (trimmed.isEmpty()) {
            return new String[0];
        }
        return trimmed.split("/+");
    }

    private static String extractQueryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = pair.substring(0, eq);
            if (k.equals(key)) {
                try {
                    return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return null;
    }
}

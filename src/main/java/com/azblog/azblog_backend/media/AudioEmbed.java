package com.azblog.azblog_backend.media;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strictly-validated audio embed descriptor for SoundCloud, Spotify, Bandcamp, and Mixcloud.
 * <p>
 * Stored in {@code archived_bodies.body_markdown} as plain, portable directives
 * ({@code ::audio[soundcloud](tracks/7207938)}) and expanded into safe, privacy-friendly
 * responsive players only AFTER HTML sanitization in {@code MarkdownRendererService}.
 */
public record AudioEmbed(Provider provider, String resourceId) {

    public enum Provider {
        SOUNDCLOUD("soundcloud", "SoundCloud", "SoundCloud-da aç ↗"),
        SPOTIFY("spotify", "Spotify", "Spotify-da aç ↗"),
        BANDCAMP("bandcamp", "Bandcamp", "Bandcamp-da aç ↗"),
        MIXCLOUD("mixcloud", "Mixcloud", "Mixcloud-da aç ↗");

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
                case "soundcloud" -> Optional.of(SOUNDCLOUD);
                case "spotify" -> Optional.of(SPOTIFY);
                case "bandcamp" -> Optional.of(BANDCAMP);
                case "mixcloud" -> Optional.of(MIXCLOUD);
                default -> Optional.empty();
            };
        }
    }

    private static final Pattern SOUNDCLOUD_API_ID = Pattern.compile("^(tracks|playlists)/[0-9]{1,15}$");
    private static final Pattern SOUNDCLOUD_WEB_TRACK = Pattern.compile("^[A-Za-z0-9_-]{1,80}/[A-Za-z0-9_.-]{1,120}$");
    private static final Pattern SOUNDCLOUD_WEB_SET = Pattern.compile("^[A-Za-z0-9_-]{1,80}/sets/[A-Za-z0-9_.-]{1,120}$");
    private static final Set<String> SOUNDCLOUD_RESERVED_FIRST_SEGMENTS = Set.of(
            "discover", "stream", "search", "you", "charts", "upload", "pages",
            "terms-of-use", "imprint", "mobile", "people", "stations", "messages",
            "settings", "notifications", "tracks", "playlists", "users", "likes",
            "sets", "signin", "signup", "pro", "jobs", "press", "popular", "tags"
    );

    private static final Pattern SPOTIFY_ID = Pattern.compile("^(track|album|playlist|episode|show)/[A-Za-z0-9]{22}$");
    private static final Pattern BANDCAMP_ID = Pattern.compile("^(album|track)/[0-9]{4,15}$");
    private static final Pattern MIXCLOUD_ID = Pattern.compile("^[A-Za-z0-9_.-]{1,80}/[A-Za-z0-9_.-]{1,140}$");
    private static final Set<String> MIXCLOUD_RESERVED_FIRST_SEGMENTS = Set.of(
            "discover", "categories", "live", "pro", "upload", "dashboard",
            "settings", "search", "developers", "about", "terms", "privacy",
            "press", "jobs", "widget", "oembed", "login", "signup"
    );

    private static final Pattern DIRECTIVE_EXACT = Pattern.compile(
            "^::audio\\[(soundcloud|spotify|bandcamp|mixcloud)]\\(([A-Za-z0-9_./-]{5,220})\\)$"
    );
    private static final Pattern DIRECTIVE_FIND = Pattern.compile(
            "::audio\\[(soundcloud|spotify|bandcamp|mixcloud)]\\(([A-Za-z0-9_./-]{5,220})\\)"
    );
    private static final Pattern BANDCAMP_PARAM = Pattern.compile("(?:^|/)((?:album|track))=([0-9]{4,15})(?:/|$)");

    public String toDirective() {
        return "::audio[" + provider.key() + "](" + resourceId + ")";
    }

    /**
     * Returns a public human-browsable URL for opening the audio on the original platform,
     * or {@code null} when only a numeric API/embed ID is available (e.g. SoundCloud {@code tracks/7207938}
     * or Bandcamp {@code album/123456}).
     */
    public String externalUrl() {
        return switch (provider) {
            case SOUNDCLOUD -> isSoundCloudApiId(resourceId) ? null : "https://soundcloud.com/" + resourceId;
            case SPOTIFY -> "https://open.spotify.com/" + resourceId;
            case BANDCAMP -> null;
            case MIXCLOUD -> "https://www.mixcloud.com/" + resourceId + "/";
        };
    }

    public String embedUrl() {
        return switch (provider) {
            case SOUNDCLOUD -> {
                String targetUrl = isSoundCloudApiId(resourceId)
                        ? "https://api.soundcloud.com/" + resourceId
                        : "https://soundcloud.com/" + resourceId;
                yield "https://w.soundcloud.com/player/?url="
                        + URLEncoder.encode(targetUrl, StandardCharsets.UTF_8)
                        + "&color=%23b5382a&auto_play=false&hide_related=true"
                        + "&show_comments=false&show_user=true&show_reposts=false&show_teaser=false";
            }
            case SPOTIFY -> "https://open.spotify.com/embed/" + resourceId + "?utm_source=generator";
            case BANDCAMP -> {
                int slash = resourceId.indexOf('/');
                String kind = resourceId.substring(0, slash);
                String id = resourceId.substring(slash + 1);
                yield "https://bandcamp.com/EmbeddedPlayer/" + kind + "=" + id
                        + "/size=large/bgcol=ffffff/linkcol=b5382a/tracklist=false/artwork=small/transparent=true/";
            }
            case MIXCLOUD -> "https://player-widget.mixcloud.com/widget/iframe/?hide_cover=1&light=1&feed="
                    + URLEncoder.encode("/" + resourceId + "/", StandardCharsets.UTF_8);
        };
    }

    /**
     * CSS modifier class for matching the provider's natural player height without inline styles.
     */
    public String frameModifierClass() {
        return switch (provider) {
            case SOUNDCLOUD -> isSoundCloudPlaylist(resourceId) ? "reader-audio-frame--playlist" : "";
            case SPOTIFY -> isSpotifyTall(resourceId) ? "reader-audio-frame--spotify-tall" : "reader-audio-frame--spotify";
            case BANDCAMP, MIXCLOUD -> "reader-audio-frame--compact";
        };
    }

    public static Optional<AudioEmbed> parseDirective(String text) {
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
        return Optional.of(new AudioEmbed(provider.get(), id));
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

    public static String stripDirectives(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return DIRECTIVE_FIND.matcher(text).replaceAll(" ");
    }

    public static boolean isValidId(Provider provider, String id) {
        if (provider == null || id == null || id.isBlank() || id.contains("..")) {
            return false;
        }
        return switch (provider) {
            case SOUNDCLOUD -> isValidSoundCloudId(id);
            case SPOTIFY -> SPOTIFY_ID.matcher(id).matches();
            case BANDCAMP -> BANDCAMP_ID.matcher(id).matches();
            case MIXCLOUD -> isValidMixcloudId(id);
        };
    }

    private static boolean isValidSoundCloudId(String id) {
        if (SOUNDCLOUD_API_ID.matcher(id).matches()) {
            return true;
        }
        if (SOUNDCLOUD_WEB_SET.matcher(id).matches() || SOUNDCLOUD_WEB_TRACK.matcher(id).matches()) {
            int slash = id.indexOf('/');
            String first = id.substring(0, slash).toLowerCase(Locale.ROOT);
            return !SOUNDCLOUD_RESERVED_FIRST_SEGMENTS.contains(first);
        }
        return false;
    }

    private static boolean isValidMixcloudId(String id) {
        if (!MIXCLOUD_ID.matcher(id).matches()) {
            return false;
        }
        int slash = id.indexOf('/');
        String first = id.substring(0, slash).toLowerCase(Locale.ROOT);
        return !MIXCLOUD_RESERVED_FIRST_SEGMENTS.contains(first);
    }

    private static boolean isSoundCloudApiId(String id) {
        return id != null && (id.startsWith("tracks/") || id.startsWith("playlists/"));
    }

    private static boolean isSoundCloudPlaylist(String id) {
        return id != null && (id.startsWith("playlists/") || id.contains("/sets/"));
    }

    private static boolean isSpotifyTall(String id) {
        return id != null && (id.startsWith("album/") || id.startsWith("playlist/") || id.startsWith("show/"));
    }

    /**
     * Parses a modern iframe, legacy Flash player, Wayback-wrapped, or canonical track/playlist URL
     * into an {@link AudioEmbed}.
     */
    public static Optional<AudioEmbed> parseUrl(String rawUrl) {
        return parseUrl(rawUrl, 0);
    }

    private static Optional<AudioEmbed> parseUrl(String rawUrl, int depth) {
        if (rawUrl == null || rawUrl.isBlank() || depth > 2) {
            return Optional.empty();
        }
        String cleaned = WaybackUrlResolver.stripWaybackPrefix(rawUrl.trim());
        if (cleaned == null || cleaned.isBlank()) {
            return Optional.empty();
        }
        cleaned = cleaned.replace("&amp;", "&").replace("&#038;", "&");
        if (cleaned.startsWith("//")) {
            cleaned = "https:" + cleaned;
        }
        if (!cleaned.regionMatches(true, 0, "http://", 0, 7)
                && !cleaned.regionMatches(true, 0, "https://", 0, 8)) {
            String lower = cleaned.toLowerCase(Locale.ROOT);
            if (lower.contains("soundcloud.com") || lower.contains("spotify.com")
                    || lower.contains("bandcamp.com") || lower.contains("mixcloud.com")) {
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

        // SoundCloud
        if (host.equals("w.soundcloud.com") || host.equals("player.soundcloud.com")) {
            String innerUrl = extractQueryParam(query, "url");
            if (innerUrl != null && !innerUrl.isBlank()) {
                return parseUrl(innerUrl, depth + 1);
            }
            return Optional.empty();
        }
        if (host.equals("api.soundcloud.com")) {
            String[] segments = splitPath(path);
            if (segments.length >= 2 && ("tracks".equals(segments[0]) || "playlists".equals(segments[0]))) {
                return buildIfValid(Provider.SOUNDCLOUD, segments[0] + "/" + segments[1]);
            }
            return Optional.empty();
        }
        if (host.equals("soundcloud.com")) {
            String[] segments = splitPath(path);
            if (segments.length == 2) {
                return buildIfValid(Provider.SOUNDCLOUD, segments[0] + "/" + segments[1]);
            }
            if (segments.length == 3 && "sets".equals(segments[1])) {
                return buildIfValid(Provider.SOUNDCLOUD, segments[0] + "/sets/" + segments[2]);
            }
            return Optional.empty();
        }

        // Spotify
        if (host.equals("open.spotify.com") || host.equals("play.spotify.com")) {
            String[] segments = splitPath(path);
            int idx = 0;
            if (idx < segments.length && segments[idx].startsWith("intl-")) {
                idx++;
            }
            if (idx < segments.length && "embed".equals(segments[idx])) {
                idx++;
            }
            if (idx + 1 < segments.length) {
                return buildIfValid(Provider.SPOTIFY, segments[idx] + "/" + segments[idx + 1]);
            }
            return Optional.empty();
        }

        // Bandcamp EmbeddedPlayer
        if (host.equals("bandcamp.com") && path.toLowerCase(Locale.ROOT).startsWith("/embeddedplayer/")) {
            String trackId = null;
            String albumId = null;
            Matcher m = BANDCAMP_PARAM.matcher(path);
            while (m.find()) {
                if ("track".equals(m.group(1))) {
                    trackId = m.group(2);
                } else if ("album".equals(m.group(1))) {
                    albumId = m.group(2);
                }
            }
            if (trackId != null) {
                return buildIfValid(Provider.BANDCAMP, "track/" + trackId);
            }
            if (albumId != null) {
                return buildIfValid(Provider.BANDCAMP, "album/" + albumId);
            }
            return Optional.empty();
        }

        // Mixcloud
        if (host.equals("player-widget.mixcloud.com") || (host.equals("mixcloud.com") && path.startsWith("/widget/iframe"))) {
            String feed = extractQueryParam(query, "feed");
            if (feed != null && !feed.isBlank()) {
                if (feed.startsWith("http://") || feed.startsWith("https://")) {
                    return parseUrl(feed, depth + 1);
                }
                String[] segments = splitPath(feed);
                if (segments.length == 2) {
                    return buildIfValid(Provider.MIXCLOUD, segments[0] + "/" + segments[1]);
                }
            }
            return Optional.empty();
        }
        if (host.equals("mixcloud.com")) {
            String[] segments = splitPath(path);
            if (segments.length == 2) {
                return buildIfValid(Provider.MIXCLOUD, segments[0] + "/" + segments[1]);
            }
            return Optional.empty();
        }

        return Optional.empty();
    }

    /**
     * Extracts a SoundCloud embed from a legacy WordPress {@code [soundcloud url="..."]} shortcode.
     */
    public static Optional<AudioEmbed> parseWordPressShortcode(String shortcode) {
        if (shortcode == null || shortcode.isBlank()) {
            return Optional.empty();
        }
        Matcher m = Pattern.compile("\\[soundcloud\\b[^\\]]*?\\burl\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)'|([^\\s\\]/]+))",
                Pattern.CASE_INSENSITIVE).matcher(shortcode);
        if (m.find()) {
            String url = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
            return parseUrl(url);
        }
        return Optional.empty();
    }

    private static Optional<AudioEmbed> buildIfValid(Provider provider, String candidate) {
        if (candidate == null) {
            return Optional.empty();
        }
        String trimmed = candidate.trim();
        return isValidId(provider, trimmed)
                ? Optional.of(new AudioEmbed(provider, trimmed))
                : Optional.empty();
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

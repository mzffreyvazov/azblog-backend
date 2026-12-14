package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.ExtractionConfig;
import com.azblog.azblog_backend.blog.IngestMethod;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Queries the Internet Archive Wayback CDX API, filters non-article URLs,
 * fetches snapshots politely, and converts clean article HTML to Markdown.
 */
@Component
public class WaybackCdxIngestionStrategy implements IngestionStrategy {

    private static final Logger log = LoggerFactory.getLogger(WaybackCdxIngestionStrategy.class);
    private static final int MIN_ARTICLE_CHARS = 80;

    private static final List<String> DEFAULT_EXCLUDED_PATTERNS = List.of(
            "/tag/", "/category/", "/page/", "/feed/", "/wp-",
            "/author/", "/comments/", "/trackback/", "/xmlrpc", "/search/"
    );
    private static final List<String> STATIC_EXTENSIONS = List.of(
            ".xml", ".rss", ".atom", ".css", ".js", ".jpg", ".jpeg",
            ".png", ".gif", ".webp", ".svg", ".ico", ".pdf", ".txt", ".json"
    );
    private static final Pattern DATE_ARCHIVE_PATH = Pattern.compile("^/\\d{4}(?:/\\d{2}(?:/\\d{2})?)?/?$");
    private static final Pattern URL_DATE_PATTERN = Pattern.compile("/(\\d{4})/(\\d{2})/(\\d{2})/");
    private static final DateTimeFormatter CDX_TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final IngestionHttpClient httpClient;
    private final ContentExtractor contentExtractor;
    private final IngestionProperties properties;
    private final ObjectMapper objectMapper;

    public WaybackCdxIngestionStrategy(IngestionHttpClient httpClient,
                                       ContentExtractor contentExtractor,
                                       IngestionProperties properties,
                                       ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.contentExtractor = contentExtractor;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(IngestMethod method) {
        return method == IngestMethod.WAYBACK_CDX;
    }

    @Override
    public List<RawPost> fetch(Blog blog, Set<String> existingCanonicalUrls) {
        String host = UrlNormalizer.extractHost(blog.getBaseUrl());
        if (host.isBlank()) {
            log.warn("Cannot determine host for Wayback blog '{}'", blog.getName());
            return List.of();
        }

        String cdxUrl = "https://web.archive.org/cdx/search/cdx?url="
                + URLEncoder.encode(host + "/*", StandardCharsets.UTF_8)
                + "&output=json&filter=statuscode:200&filter=mimetype:text/html&collapse=urlkey"
                + "&limit=" + properties.getCdxLimit();

        List<CdxCandidate> candidates;
        try {
            String json = httpClient.fetchUtf8(cdxUrl);
            candidates = parseAndFilterCandidates(json, blog, existingCanonicalUrls);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to query Wayback CDX API for " + host + ": " + e.getMessage(), e);
        }

        log.info("Wayback CDX returned {} eligible new candidate URLs for '{}'", candidates.size(), blog.getName());

        List<RawPost> results = new ArrayList<>();
        int maxPosts = properties.getMaxPostsPerRun();

        for (int i = 0; i < candidates.size() && results.size() < maxPosts; i++) {
            CdxCandidate candidate = candidates.get(i);
            if (i > 0 && properties.getWaybackDelayMs() > 0) {
                try {
                    Thread.sleep(properties.getWaybackDelayMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            String snapshotRawUrl = "https://web.archive.org/web/" + candidate.timestamp() + "id_/" + candidate.originalUrl();
            String snapshotBrowseUrl = "https://web.archive.org/web/" + candidate.timestamp() + "/" + candidate.originalUrl();

            try {
                String html = httpClient.fetchUtf8(snapshotRawUrl);
                RawPost post = extractSnapshot(blog, candidate, snapshotBrowseUrl, html);
                if (post != null) {
                    results.add(post);
                }
            } catch (Exception e) {
                log.warn("Failed fetching Wayback snapshot {}: {}", snapshotRawUrl, e.getMessage());
            }
        }

        return results;
    }

    private List<CdxCandidate> parseAndFilterCandidates(String json,
                                                      Blog blog,
                                                      Set<String> existingCanonicalUrls) throws Exception {
        JsonNode root = objectMapper.readTree(json);
        if (!root.isArray() || root.size() <= 1) {
            return List.of();
        }

        List<String> customExcludes = blog.getExtractionConfig() != null
                ? blog.getExtractionConfig().getExcludeUrlPatterns()
                : List.of();

        Map<String, CdxCandidate> deduped = new LinkedHashMap<>();
        for (int i = 1; i < root.size(); i++) {
            JsonNode row = root.get(i);
            if (!row.isArray() || row.size() < 3) {
                continue;
            }
            String timestamp = row.get(1).asText("");
            String original = row.get(2).asText("");
            if (!isArticleUrl(original, customExcludes)) {
                continue;
            }
            String canonicalUrl = UrlNormalizer.normalizeForBlog(original, blog.getBaseUrl());
            if (existingCanonicalUrls.contains(canonicalUrl)) {
                continue;
            }
            CdxCandidate current = deduped.get(canonicalUrl);
            if (current == null || timestamp.compareTo(current.timestamp()) > 0) {
                deduped.put(canonicalUrl, new CdxCandidate(timestamp, original, canonicalUrl));
            }
        }

        return new ArrayList<>(deduped.values());
    }

    boolean isArticleUrl(String originalUrl, List<String> customExcludes) {
        if (originalUrl == null || originalUrl.isBlank()) {
            return false;
        }
        if (originalUrl.contains("?") || originalUrl.contains("#")) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(originalUrl.trim());
        } catch (Exception e) {
            return false;
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return false;
        }

        String lowerPath = path.toLowerCase(Locale.ROOT);
        if (DATE_ARCHIVE_PATH.matcher(lowerPath).matches()) {
            return false;
        }
        for (String ext : STATIC_EXTENSIONS) {
            if (lowerPath.endsWith(ext)) {
                return false;
            }
        }
        for (String pattern : DEFAULT_EXCLUDED_PATTERNS) {
            if (lowerPath.contains(pattern)) {
                return false;
            }
        }
        if (customExcludes != null) {
            for (String pattern : customExcludes) {
                if (pattern != null && !pattern.isBlank() && lowerPath.contains(pattern.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
        }
        return true;
    }

    private RawPost extractSnapshot(Blog blog,
                                    CdxCandidate candidate,
                                    String snapshotBrowseUrl,
                                    String html) {
        Document doc = Jsoup.parse(html, candidate.originalUrl());
        ExtractionConfig config = blog.getExtractionConfig();
        ContentExtractor.ExtractedContent extracted =
                contentExtractor.extractFromHtml(candidate.originalUrl(), html, config, true);

        if (extracted.plainText().length() < MIN_ARTICLE_CHARS || extracted.markdown().isBlank()) {
            log.debug("Skipping thin/non-article Wayback page {}", candidate.originalUrl());
            return null;
        }

        String title = resolveTitle(doc, blog, extracted.title());
        if (title.isBlank()) {
            return null;
        }

        OffsetDateTime publishedAt = resolvePublishedAt(doc, candidate.originalUrl(), candidate.timestamp());
        List<String> tags = extractTags(doc);

        return new RawPost(
                title,
                candidate.canonicalUrl(),
                snapshotBrowseUrl,
                candidate.timestamp(),
                blog.getAuthor(),
                null,
                publishedAt,
                extracted.excerpt(),
                extracted.plainText(),
                extracted.markdown(),
                extracted.wordCount(),
                tags
        );
    }

    private String resolveTitle(Document doc, Blog blog, String readabilityTitle) {
        String siteTitle = contentExtractor.cleanText(blog.getName());
        Element ogTitle = doc.selectFirst("meta[property=og:title]");
        if (ogTitle != null) {
            String candidate = contentExtractor.cleanText(ogTitle.attr("content"));
            if (!candidate.isBlank() && !candidate.equalsIgnoreCase(siteTitle)
                    && !candidate.equalsIgnoreCase("Əli Novruzovun bloqu")) {
                return candidate;
            }
        }

        for (String selector : List.of("h1.entry-title", "h1.post-title", "div.post h2", "article h1", "article h2", "h2#post-19")) {
            Element el = doc.selectFirst(selector);
            if (el != null) {
                String candidate = contentExtractor.cleanText(el.text());
                if (!candidate.isBlank()) {
                    return candidate;
                }
            }
        }

        if (readabilityTitle != null && !readabilityTitle.isBlank()) {
            int pipeIdx = readabilityTitle.indexOf(" | ");
            if (pipeIdx > 0) {
                return contentExtractor.cleanText(readabilityTitle.substring(0, pipeIdx));
            }
            return contentExtractor.cleanText(readabilityTitle);
        }

        String docTitle = contentExtractor.cleanText(doc.title());
        int pipeIdx = docTitle.indexOf(" | ");
        return pipeIdx > 0 ? contentExtractor.cleanText(docTitle.substring(0, pipeIdx)) : docTitle;
    }

    private OffsetDateTime resolvePublishedAt(Document doc, String originalUrl, String waybackTimestamp) {
        for (String selector : List.of("meta[property=article:published_time]", "meta[name=pubdate]", "time[datetime]")) {
            Element el = doc.selectFirst(selector);
            if (el != null) {
                String val = el.hasAttr("content") ? el.attr("content") : el.attr("datetime");
                if (val != null && !val.isBlank()) {
                    try {
                        return OffsetDateTime.parse(val.trim());
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        Matcher urlMatcher = URL_DATE_PATTERN.matcher(originalUrl);
        if (urlMatcher.find()) {
            try {
                int year = Integer.parseInt(urlMatcher.group(1));
                int month = Integer.parseInt(urlMatcher.group(2));
                int day = Integer.parseInt(urlMatcher.group(3));
                return OffsetDateTime.of(year, month, day, 0, 0, 0, 0, ZoneOffset.UTC);
            } catch (Exception ignored) {
            }
        }

        if (waybackTimestamp != null && waybackTimestamp.length() >= 14) {
            try {
                LocalDateTime ldt = LocalDateTime.parse(waybackTimestamp.substring(0, 14), CDX_TIMESTAMP_FORMAT);
                return ldt.atOffset(ZoneOffset.UTC);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private List<String> extractTags(Document doc) {
        List<String> tags = new ArrayList<>();
        for (Element link : doc.select("a[rel=tag]")) {
            String text = contentExtractor.cleanText(link.text());
            if (!text.isBlank() && !tags.contains(text)) {
                tags.add(text);
            }
        }
        return tags;
    }

    private record CdxCandidate(String timestamp, String originalUrl, String canonicalUrl) {
    }
}

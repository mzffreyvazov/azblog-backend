package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.ExtractionConfig;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.media.AudioEmbed;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.rometools.modules.mediarss.MediaEntryModule;
import com.rometools.modules.mediarss.types.MediaContent;
import com.rometools.modules.mediarss.types.Thumbnail;
import com.rometools.rome.feed.module.DCModule;
import com.rometools.rome.feed.synd.SyndCategory;
import com.rometools.rome.feed.synd.SyndContent;
import com.rometools.rome.feed.synd.SyndEnclosure;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.feed.synd.SyndLink;
import com.rometools.rome.io.SyndFeedInput;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Queries the Internet Archive Wayback CDX API, filters non-article URLs,
 * fetches snapshots politely, and converts clean article HTML to Markdown.
 */
@Component
public class WaybackCdxIngestionStrategy implements IngestionStrategy {

    private static final Logger log = LoggerFactory.getLogger(WaybackCdxIngestionStrategy.class);
    private static final int MIN_ARTICLE_CHARS = 40;
    private static final int FEED_CDX_LIMIT = 120;
    private static final int MAX_ARCHIVED_FEED_CAPTURES = 35;
    private static final Pattern BLOGGER_THUMB_SIZE = Pattern.compile("/s\\d+(?:-[a-z0-9]+)*/", Pattern.CASE_INSENSITIVE);

    private static final List<String> DEFAULT_EXCLUDED_PATTERNS = List.of(
            "/tag/", "/category/", "/page/", "/feed/", "/wp-",
            "/author/", "/comments/", "/trackback/", "/xmlrpc", "/search/", "/amp/",
            "/.well-known/", "/cgi-sys/", "/cdn-cgi/"
    );
    private static final List<String> STATIC_EXTENSIONS = List.of(
            ".xml", ".rss", ".atom", ".css", ".js", ".jpg", ".jpeg",
            ".png", ".gif", ".webp", ".svg", ".ico", ".pdf", ".txt", ".json", ".cgi"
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
        List<RawPost> results = new ArrayList<>();
        fetchAndConsume(blog, existingCanonicalUrls, properties.getMaxPostsPerRun(), results::add);
        return results;
    }

    @Override
    public int fetchAndConsume(Blog blog,
                               Set<String> existingCanonicalUrls,
                               int maxPosts,
                               Consumer<RawPost> onPost) {
        String host = UrlNormalizer.extractHost(blog.getBaseUrl());
        if (host.isBlank()) {
            log.warn("Cannot determine host for Wayback blog '{}'", blog.getName());
            return 0;
        }

        ExtractionConfig config = blog.getExtractionConfig();
        String waybackTo = config != null ? config.getWaybackTo() : null;
        Map<String, Integer> patternLimits = config != null && config.getPatternLimits() != null
                ? config.getPatternLimits()
                : Map.of();
        Map<String, Integer> patternCounts = initExistingPatternCounts(existingCanonicalUrls, patternLimits);

        Set<String> effectiveExistingUrls = new HashSet<>(existingCanonicalUrls);
        Set<String> effectiveExistingDedupKeys = new HashSet<>();
        for (String existing : existingCanonicalUrls) {
            String key = UrlNormalizer.dedupKey(existing);
            if (!key.isEmpty()) {
                effectiveExistingDedupKeys.add(key);
            }
        }

        int extractedCount = 0;

        // Phase 1: Harvest archived Atom/RSS feed snapshots (fast, full-HTML bodies even for JS-only themes like Blogger Dynamic Views).
        extractedCount += fetchFromArchivedFeeds(
                blog, host, waybackTo, maxPosts, extractedCount,
                effectiveExistingUrls, effectiveExistingDedupKeys,
                patternLimits, patternCounts, onPost
        );

        if (maxPosts > 0 && extractedCount >= maxPosts) {
            return extractedCount;
        }

        // Phase 2: Harvest individual archived HTML pages for any posts not covered by archived feeds.
        String cdxUrl = "https://web.archive.org/cdx/search/cdx?url="
                + URLEncoder.encode(host + "/*", StandardCharsets.UTF_8)
                + "&output=json&fl=timestamp,original"
                + "&filter=statuscode:200&filter=mimetype:text/html"
                + "&filter=" + URLEncoder.encode("!original:.*\\?.*", StandardCharsets.UTF_8)
                + (waybackTo != null && !waybackTo.isBlank() ? "&to=" + URLEncoder.encode(waybackTo.trim(), StandardCharsets.UTF_8) : "")
                + "&collapse=urlkey"
                + (properties.getCdxLimit() > 0 ? "&limit=" + properties.getCdxLimit() : "");

        List<CdxCandidate> candidates;
        try {
            String json = httpClient.fetchUtf8(cdxUrl);
            candidates = parseAndFilterCandidates(json, blog, effectiveExistingUrls);
        } catch (Exception e) {
            if (extractedCount > 0) {
                log.warn("Wayback HTML CDX failed for {} after recovering {} post(s) from archived feeds: {}",
                        host, extractedCount, e.getMessage());
                return extractedCount;
            }
            throw new IllegalStateException("Failed to query Wayback CDX API for " + host + ": " + e.getMessage(), e);
        }

        log.info("Wayback CDX returned {} eligible new HTML candidate URLs for '{}' (already recovered from feeds={}, maxPosts={})",
                candidates.size(), blog.getName(), extractedCount, maxPosts <= 0 ? "ALL" : maxPosts);

        int fetchIndex = 0;
        for (CdxCandidate candidate : candidates) {
            if (maxPosts > 0 && extractedCount >= maxPosts) {
                break;
            }
            if (exceedsPatternLimit(candidate.canonicalUrl(), patternLimits, patternCounts)) {
                continue;
            }
            if (fetchIndex > 0 && properties.getWaybackDelayMs() > 0) {
                try {
                    Thread.sleep(properties.getWaybackDelayMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            fetchIndex++;

            String snapshotRawUrl = "https://web.archive.org/web/" + candidate.timestamp() + "id_/" + candidate.originalUrl();
            String snapshotBrowseUrl = "https://web.archive.org/web/" + candidate.timestamp() + "/" + candidate.originalUrl();

            RawPost post = fetchAndExtractWithFallback(blog, candidate, snapshotRawUrl, snapshotBrowseUrl);
            if (post != null) {
                onPost.accept(post);
                extractedCount++;
                incrementPatternCounts(candidate.canonicalUrl(), patternLimits, patternCounts);
                if (extractedCount % 20 == 0) {
                    log.info("Wayback backfill progress for '{}': {} posts saved",
                            blog.getName(), extractedCount);
                }
            }
        }

        return extractedCount;
    }

    private int fetchFromArchivedFeeds(Blog blog,
                                       String host,
                                       String waybackTo,
                                       int maxPosts,
                                       int alreadyExtracted,
                                       Set<String> effectiveExistingUrls,
                                       Set<String> effectiveExistingDedupKeys,
                                       Map<String, Integer> patternLimits,
                                       Map<String, Integer> patternCounts,
                                       Consumer<RawPost> onPost) {
        List<CaptureRef> feedCaptures = discoverArchivedFeedCaptures(blog, host, waybackTo);
        if (feedCaptures.isEmpty()) {
            return 0;
        }
        log.info("Discovered {} archived feed capture(s) for '{}' on Wayback", feedCaptures.size(), blog.getName());

        ExtractionConfig config = blog.getExtractionConfig();
        List<String> customExcludes = config != null ? config.getExcludeUrlPatterns() : List.of();
        List<String> includePatterns = config != null ? config.getIncludeUrlPatterns() : List.of();

        int recovered = 0;
        int fetchIndex = 0;
        for (CaptureRef capture : feedCaptures) {
            if (maxPosts > 0 && alreadyExtracted + recovered >= maxPosts) {
                break;
            }
            if (fetchIndex > 0 && properties.getWaybackDelayMs() > 0) {
                try {
                    Thread.sleep(properties.getWaybackDelayMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            fetchIndex++;

            String rawFeedUrl = "https://web.archive.org/web/" + capture.timestamp() + "id_/" + capture.originalUrl();
            try {
                String xml = httpClient.fetchUtf8(rawFeedUrl);
                List<RawPost> posts = extractPostsFromArchivedFeedXml(
                        blog, xml, capture.timestamp(), customExcludes, includePatterns, effectiveExistingDedupKeys);
                for (RawPost post : posts) {
                    if (maxPosts > 0 && alreadyExtracted + recovered >= maxPosts) {
                        break;
                    }
                    if (exceedsPatternLimit(post.canonicalUrl(), patternLimits, patternCounts)) {
                        continue;
                    }
                    String dedupKey = UrlNormalizer.dedupKey(post.canonicalUrl());
                    if (!effectiveExistingDedupKeys.add(dedupKey)) {
                        continue;
                    }
                    effectiveExistingUrls.add(post.canonicalUrl());
                    onPost.accept(post);
                    recovered++;
                    incrementPatternCounts(post.canonicalUrl(), patternLimits, patternCounts);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.debug("Failed fetching/parsing archived feed capture {}: {}", rawFeedUrl, e.getMessage());
            }
        }

        if (recovered > 0) {
            log.info("Recovered {} post(s) from archived Wayback feeds for '{}'", recovered, blog.getName());
        }
        return recovered;
    }

    private List<CaptureRef> discoverArchivedFeedCaptures(Blog blog, String host, String waybackTo) {
        String feedQueryTarget = resolveArchivedFeedQueryTarget(blog, host);
        if (feedQueryTarget == null || feedQueryTarget.isBlank()) {
            return List.of();
        }
        String cdxUrl = "https://web.archive.org/cdx/search/cdx?url="
                + URLEncoder.encode(feedQueryTarget, StandardCharsets.UTF_8)
                + "&output=json&fl=timestamp,original"
                + "&filter=statuscode:200"
                + (waybackTo != null && !waybackTo.isBlank() ? "&to=" + URLEncoder.encode(waybackTo.trim(), StandardCharsets.UTF_8) : "")
                + "&collapse=digest&limit=" + FEED_CDX_LIMIT;
        try {
            String body = httpClient.fetchUtf8(cdxUrl);
            if (body == null || !body.stripLeading().startsWith("[")) {
                return List.of();
            }
            JsonNode root = objectMapper.readTree(body);
            if (!root.isArray() || root.size() <= 1) {
                return List.of();
            }
            List<CaptureRef> refs = new ArrayList<>();
            for (int i = 1; i < root.size(); i++) {
                JsonNode row = root.get(i);
                if (!row.isArray() || row.size() < 2) {
                    continue;
                }
                String ts = row.get(0).asString("");
                String orig = row.get(1).asString("");
                if (!ts.isBlank() && !orig.isBlank()) {
                    refs.add(new CaptureRef(ts, orig));
                }
            }
            refs.sort(Comparator.comparing(CaptureRef::timestamp).reversed());
            return selectSpreadCaptures(refs, MAX_ARCHIVED_FEED_CAPTURES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.warn("Wayback archived feed discovery failed for {} (will continue with HTML CDX): {}",
                    feedQueryTarget, e.getMessage());
            return List.of();
        }
    }

    static String resolveArchivedFeedQueryTarget(Blog blog, String host) {
        if (blog != null && blog.getFeedUrl() != null && !blog.getFeedUrl().isBlank()) {
            try {
                URI uri = URI.create(blog.getFeedUrl().trim());
                if (uri.getHost() != null && !uri.getHost().isBlank()) {
                    String path = uri.getRawPath() != null && !uri.getRawPath().isBlank() ? uri.getRawPath() : "/feed/";
                    return uri.getHost().toLowerCase(Locale.ROOT) + path;
                }
            } catch (Exception ignored) {
            }
        }
        if (host == null || host.isBlank()) {
            return null;
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (lowerHost.contains(".blogspot.")) {
            return lowerHost + "/feeds/posts/default";
        }
        return lowerHost + "/feed/";
    }

    /**
     * Selects up to {@code maxCaptures} evenly spread snapshots across a newest-first list,
     * always retaining the newest and oldest captures so the full archive timeline is covered.
     */
    static List<CaptureRef> selectSpreadCaptures(List<CaptureRef> newestFirst, int maxCaptures) {
        if (newestFirst == null || newestFirst.isEmpty() || maxCaptures <= 0) {
            return List.of();
        }
        if (newestFirst.size() <= maxCaptures) {
            return List.copyOf(newestFirst);
        }
        if (maxCaptures == 1) {
            return List.of(newestFirst.get(0));
        }
        Set<Integer> indices = new LinkedHashSet<>();
        int last = newestFirst.size() - 1;
        for (int i = 0; i < maxCaptures; i++) {
            int idx = (int) Math.round((double) i * last / (maxCaptures - 1));
            indices.add(Math.max(0, Math.min(last, idx)));
        }
        List<CaptureRef> selected = new ArrayList<>(indices.size());
        for (int idx : indices) {
            selected.add(newestFirst.get(idx));
        }
        return selected;
    }

    List<RawPost> extractPostsFromArchivedFeedXml(Blog blog,
                                                  String rawXml,
                                                  String captureTimestamp,
                                                  List<String> customExcludes,
                                                  List<String> includePatterns,
                                                  Set<String> alreadyKnownDedupKeys) {
        if (rawXml == null || rawXml.isBlank()) {
            return List.of();
        }
        String cleaned = stripLeadingBomAndNoise(rawXml);
        if (cleaned.isEmpty() || !cleaned.startsWith("<")) {
            return List.of();
        }

        SyndFeed feed;
        try {
            feed = new SyndFeedInput().build(new StringReader(cleaned));
        } catch (Exception e) {
            log.debug("Failed parsing archived feed XML for '{}': {}", blog.getName(), e.getMessage());
            return List.of();
        }

        List<RawPost> results = new ArrayList<>();
        Set<String> seenInFeed = new HashSet<>();
        for (SyndEntry entry : feed.getEntries()) {
            String rawLink = resolveFeedEntryLink(entry);
            if (!UrlNormalizer.isHttpUrl(rawLink) || !isArticleUrl(rawLink, customExcludes, includePatterns)) {
                continue;
            }
            String canonicalUrl = UrlNormalizer.normalizeForBlog(rawLink, blog.getBaseUrl());
            if (canonicalUrl == null) {
                continue;
            }
            String dedupKey = UrlNormalizer.dedupKey(canonicalUrl);
            if (dedupKey.isEmpty()
                    || (alreadyKnownDedupKeys != null && alreadyKnownDedupKeys.contains(dedupKey))
                    || !seenInFeed.add(dedupKey)) {
                continue;
            }

            String rawTitle = entry.getTitle() != null ? entry.getTitle() : "";
            String title = contentExtractor.cleanText(Jsoup.parseBodyFragment(rawTitle).text());
            if (title.isBlank()) {
                continue;
            }

            String entryHtml = extractFeedEntryHtml(entry);
            if (entryHtml.isBlank()) {
                continue;
            }

            ContentExtractor.ExtractedContent extracted =
                    contentExtractor.extractFromFragment(canonicalUrl, entryHtml, false);
            boolean hasMedia = extracted.markdown().contains("![")
                    || VideoEmbed.countInMarkdown(extracted.markdown()) > 0
                    || AudioEmbed.countInMarkdown(extracted.markdown()) > 0;
            if (extracted.plainText().length() < MIN_ARTICLE_CHARS && !hasMedia) {
                continue;
            }

            String author = resolveFeedEntryAuthor(entry, blog);
            OffsetDateTime publishedAt = resolveFeedEntryPublishedAt(entry, canonicalUrl, captureTimestamp);
            List<String> tags = extractFeedEntryTags(entry);
            String coverImageUrl = extractFeedEntryCoverImage(entry, entryHtml, extracted.markdown());
            String snapshotBrowseUrl = "https://web.archive.org/web/" + captureTimestamp + "/" + canonicalUrl;

            results.add(new RawPost(
                    title,
                    canonicalUrl,
                    snapshotBrowseUrl,
                    captureTimestamp,
                    author,
                    coverImageUrl,
                    publishedAt,
                    extracted.excerpt(),
                    extracted.plainText(),
                    extracted.markdown(),
                    extracted.wordCount(),
                    tags
            ));
        }
        return results;
    }

    private String stripLeadingBomAndNoise(String xml) {
        String s = xml;
        if (!s.isEmpty() && s.charAt(0) == '\uFEFF') {
            s = s.substring(1);
        }
        s = s.stripLeading();
        int lt = s.indexOf('<');
        return lt > 0 ? s.substring(lt) : s;
    }

    private String resolveFeedEntryLink(SyndEntry entry) {
        if (entry == null) {
            return null;
        }
        if (entry.getLinks() != null) {
            for (SyndLink link : entry.getLinks()) {
                if (link != null && "alternate".equalsIgnoreCase(link.getRel())
                        && "text/html".equalsIgnoreCase(link.getType())
                        && UrlNormalizer.isHttpUrl(link.getHref())) {
                    return link.getHref().trim();
                }
            }
        }
        if (UrlNormalizer.isHttpUrl(entry.getLink())) {
            return entry.getLink().trim();
        }
        if (UrlNormalizer.isHttpUrl(entry.getUri())) {
            return entry.getUri().trim();
        }
        return null;
    }

    private String extractFeedEntryHtml(SyndEntry entry) {
        if (entry.getContents() != null && !entry.getContents().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (SyndContent content : entry.getContents()) {
                if (content != null && content.getValue() != null && !content.getValue().isBlank()) {
                    sb.append(content.getValue()).append("\n");
                }
            }
            if (!sb.isEmpty()) {
                return sb.toString();
            }
        }
        if (entry.getDescription() != null && entry.getDescription().getValue() != null) {
            String rawDesc = entry.getDescription().getValue();
            String plainDesc = contentExtractor.cleanText(Jsoup.parseBodyFragment(rawDesc).text());
            if (!plainDesc.endsWith("...") && !plainDesc.endsWith("…")) {
                return rawDesc;
            }
        }
        return "";
    }

    private String resolveFeedEntryAuthor(SyndEntry entry, Blog blog) {
        String blogAuthor = blog.getAuthor();
        if (entry.getAuthor() != null && !entry.getAuthor().isBlank()) {
            String candidate = contentExtractor.resolveCanonicalAuthor(entry.getAuthor(), blogAuthor);
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        DCModule dc = (DCModule) entry.getModule(DCModule.URI);
        if (dc != null && dc.getCreator() != null && !dc.getCreator().isBlank()) {
            String candidate = contentExtractor.resolveCanonicalAuthor(dc.getCreator(), blogAuthor);
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        String fallback = contentExtractor.normalizeAuthor(blogAuthor);
        return fallback.isBlank() ? null : fallback;
    }

    private OffsetDateTime resolveFeedEntryPublishedAt(SyndEntry entry, String canonicalUrl, String captureTimestamp) {
        Date date = entry.getPublishedDate() != null ? entry.getPublishedDate() : entry.getUpdatedDate();
        if (date != null) {
            return date.toInstant().atOffset(ZoneOffset.UTC);
        }
        return resolvePublishedAt(new Document(canonicalUrl), canonicalUrl, captureTimestamp);
    }

    private List<String> extractFeedEntryTags(SyndEntry entry) {
        List<String> tags = new ArrayList<>();
        if (entry.getCategories() != null) {
            for (SyndCategory cat : entry.getCategories()) {
                if (cat != null && cat.getName() != null) {
                    String cleaned = contentExtractor.cleanText(cat.getName());
                    if (!cleaned.isBlank() && !tags.contains(cleaned)) {
                        tags.add(cleaned);
                    }
                }
            }
        }
        return tags;
    }

    private String extractFeedEntryCoverImage(SyndEntry entry, String entryHtml, String markdown) {
        String fromHtml = contentExtractor.extractFirstImageFromFragment(entryHtml);
        if (fromHtml != null) {
            return upgradeBloggerThumbnail(fromHtml);
        }
        String fromMd = contentExtractor.extractFirstImageFromMarkdown(markdown);
        if (fromMd != null) {
            return upgradeBloggerThumbnail(fromMd);
        }
        MediaEntryModule media = (MediaEntryModule) entry.getModule(MediaEntryModule.URI);
        if (media != null) {
            if (media.getMetadata() != null && media.getMetadata().getThumbnail() != null) {
                for (Thumbnail thumb : media.getMetadata().getThumbnail()) {
                    if (thumb != null && thumb.getUrl() != null && UrlNormalizer.isHttpUrl(thumb.getUrl().toString())) {
                        return upgradeBloggerThumbnail(thumb.getUrl().toString());
                    }
                }
            }
            if (media.getMediaContents() != null) {
                for (MediaContent mc : media.getMediaContents()) {
                    if (mc != null && mc.getReference() != null && UrlNormalizer.isHttpUrl(mc.getReference().toString())) {
                        return upgradeBloggerThumbnail(mc.getReference().toString());
                    }
                }
            }
        }
        if (entry.getEnclosures() != null) {
            for (SyndEnclosure enc : entry.getEnclosures()) {
                if (enc != null && enc.getType() != null && enc.getType().startsWith("image/")
                        && UrlNormalizer.isHttpUrl(enc.getUrl())) {
                    return upgradeBloggerThumbnail(enc.getUrl());
                }
            }
        }
        return null;
    }

    private String upgradeBloggerThumbnail(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        if (url.contains("bp.blogspot.com/") || url.contains("googleusercontent.com/")) {
            return BLOGGER_THUMB_SIZE.matcher(url).replaceFirst("/s1600/");
        }
        return url;
    }

    private RawPost fetchAndExtractWithFallback(Blog blog,
                                                CdxCandidate candidate,
                                                String snapshotRawUrl,
                                                String snapshotBrowseUrl) {
        try {
            String html = httpClient.fetchUtf8(snapshotRawUrl);
            RawPost post = extractSnapshot(blog, candidate, snapshotBrowseUrl, html);
            if (post != null) {
                return post;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("Failed fetching primary Wayback snapshot {}: {}", snapshotRawUrl, e.getMessage());
        }

        List<CaptureRef> alternates = findAlternateCaptures(candidate.originalUrl(), candidate.timestamp(), 3);
        for (CaptureRef alt : alternates) {
            if (properties.getWaybackDelayMs() > 0) {
                try {
                    Thread.sleep(properties.getWaybackDelayMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            String altRawUrl = "https://web.archive.org/web/" + alt.timestamp() + "id_/" + alt.originalUrl();
            String altBrowseUrl = "https://web.archive.org/web/" + alt.timestamp() + "/" + alt.originalUrl();
            CdxCandidate altCandidate = new CdxCandidate(alt.timestamp(), alt.originalUrl(), candidate.canonicalUrl());
            try {
                String html = httpClient.fetchUtf8(altRawUrl);
                RawPost post = extractSnapshot(blog, altCandidate, altBrowseUrl, html);
                if (post != null) {
                    log.info("Recovered Wayback article using alternate capture {} for {}", alt.timestamp(), candidate.canonicalUrl());
                    return post;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception e) {
                log.debug("Alternate Wayback snapshot {} failed: {}", altRawUrl, e.getMessage());
            }
        }
        return null;
    }

    /**
     * Queries Wayback CDX across all archived years for distinct HTTP 200 HTML captures
     * of {@code originalUrl}, ordered newest-first for fallback when the primary capture fails.
     */
    public List<CaptureRef> findAlternateCaptures(String originalUrl, String excludeTimestamp, int maxCaptures) {
        if (originalUrl == null || originalUrl.isBlank() || maxCaptures <= 0) {
            return List.of();
        }
        String queryUrl = "https://web.archive.org/cdx/search/cdx?url="
                + URLEncoder.encode(originalUrl.trim(), StandardCharsets.UTF_8)
                + "&output=json&fl=timestamp,original"
                + "&filter=statuscode:200&filter=mimetype:text/html"
                + "&collapse=digest&limit=20";
        try {
            String body = httpClient.fetchUtf8(queryUrl);
            if (body == null || !body.stripLeading().startsWith("[")) {
                return List.of();
            }
            JsonNode root = objectMapper.readTree(body);
            if (!root.isArray() || root.size() <= 1) {
                return List.of();
            }
            List<CaptureRef> refs = new ArrayList<>();
            for (int i = 1; i < root.size(); i++) {
                JsonNode row = root.get(i);
                if (!row.isArray() || row.size() < 2) {
                    continue;
                }
                String ts = row.get(0).asString("");
                String orig = row.get(1).asString("");
                if (ts.isBlank() || orig.isBlank() || ts.equals(excludeTimestamp)) {
                    continue;
                }
                refs.add(new CaptureRef(ts, orig));
            }
            refs.sort(Comparator.comparing(CaptureRef::timestamp).reversed());
            return selectAlternateCaptures(refs, maxCaptures);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.debug("Failed looking up alternate CDX captures for {}: {}", originalUrl, e.getMessage());
            return List.of();
        }
    }

    /**
     * Selects up to {@code maxCaptures} alternate snapshots from a newest-first list,
     * including both the newest and oldest distinct captures so blogs that later switched
     * to JS-only templates (e.g. Blogger Dynamic Views) can still recover classic HTML captures.
     */
    static List<CaptureRef> selectAlternateCaptures(List<CaptureRef> newestFirst, int maxCaptures) {
        if (newestFirst == null || newestFirst.isEmpty() || maxCaptures <= 0) {
            return List.of();
        }
        if (newestFirst.size() <= maxCaptures) {
            return List.copyOf(newestFirst);
        }
        List<CaptureRef> selected = new ArrayList<>(maxCaptures);
        selected.add(newestFirst.get(0));
        if (maxCaptures >= 2) {
            selected.add(newestFirst.get(newestFirst.size() - 1));
        }
        for (int i = 1; i < newestFirst.size() - 1 && selected.size() < maxCaptures; i++) {
            selected.add(newestFirst.get(i));
        }
        return selected;
    }

    private Map<String, Integer> initExistingPatternCounts(Set<String> existingUrls, Map<String, Integer> patternLimits) {
        Map<String, Integer> counts = new HashMap<>();
        if (patternLimits.isEmpty()) {
            return counts;
        }
        for (String pattern : patternLimits.keySet()) {
            String lowerPattern = pattern.toLowerCase(Locale.ROOT);
            int count = 0;
            for (String url : existingUrls) {
                if (url != null && url.toLowerCase(Locale.ROOT).contains(lowerPattern)) {
                    count++;
                }
            }
            counts.put(pattern, count);
        }
        return counts;
    }

    private boolean exceedsPatternLimit(String url, Map<String, Integer> limits, Map<String, Integer> counts) {
        if (limits.isEmpty()) {
            return false;
        }
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Integer> entry : limits.entrySet()) {
            if (lowerUrl.contains(entry.getKey().toLowerCase(Locale.ROOT))) {
                int current = counts.getOrDefault(entry.getKey(), 0);
                if (current >= entry.getValue()) {
                    return true;
                }
            }
        }
        return false;
    }

    private void incrementPatternCounts(String url, Map<String, Integer> limits, Map<String, Integer> counts) {
        if (limits.isEmpty()) {
            return;
        }
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        for (String pattern : limits.keySet()) {
            if (lowerUrl.contains(pattern.toLowerCase(Locale.ROOT))) {
                counts.merge(pattern, 1, Integer::sum);
            }
        }
    }

    private List<CdxCandidate> parseAndFilterCandidates(String json,
                                                      Blog blog,
                                                      Set<String> existingCanonicalUrls) throws Exception {
        JsonNode root = objectMapper.readTree(json);
        if (!root.isArray() || root.size() <= 1) {
            return List.of();
        }

        ExtractionConfig config = blog.getExtractionConfig();
        List<String> customExcludes = config != null ? config.getExcludeUrlPatterns() : List.of();
        List<String> includePatterns = config != null ? config.getIncludeUrlPatterns() : List.of();

        Set<String> existingDedupKeys = new HashSet<>();
        for (String existing : existingCanonicalUrls) {
            existingDedupKeys.add(UrlNormalizer.dedupKey(existing));
        }

        Map<String, CdxCandidate> deduped = new LinkedHashMap<>();
        for (int i = 1; i < root.size(); i++) {
            JsonNode row = root.get(i);
            if (!row.isArray() || row.size() < 2) {
                continue;
            }
            String timestamp = row.get(0).asString("");
            String original = row.get(1).asString("");
            if (!isArticleUrl(original, customExcludes, includePatterns)) {
                continue;
            }
            String canonicalUrl = UrlNormalizer.normalizeForBlog(original, blog.getBaseUrl());
            if (canonicalUrl == null) {
                continue;
            }
            String dedupKey = UrlNormalizer.dedupKey(canonicalUrl);
            if (existingCanonicalUrls.contains(canonicalUrl) || existingDedupKeys.contains(dedupKey)) {
                continue;
            }
            CdxCandidate current = deduped.get(dedupKey);
            if (current == null || timestamp.compareTo(current.timestamp()) > 0) {
                deduped.put(dedupKey, new CdxCandidate(timestamp, original, canonicalUrl));
            }
        }

        return new ArrayList<>(deduped.values());
    }

    boolean isArticleUrl(String originalUrl, List<String> customExcludes, List<String> includePatterns) {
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
        if (DATE_ARCHIVE_PATH.matcher(lowerPath).matches()
                || lowerPath.endsWith("/amp")
                || lowerPath.endsWith("/search")
                || lowerPath.endsWith("_archive.html")) {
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
        if (includePatterns != null && !includePatterns.isEmpty()) {
            boolean matched = false;
            for (String inc : includePatterns) {
                if (inc == null || inc.isBlank()) {
                    continue;
                }
                String lowerInc = inc.toLowerCase(Locale.ROOT);
                // Must match pattern AND have a slug beyond the bare section index
                if (lowerPath.contains(lowerInc) && !lowerPath.equals(lowerInc) && !lowerPath.equals(lowerInc.replaceAll("/$", ""))) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    RawPost extractSnapshot(Blog blog,
                            CdxCandidate candidate,
                            String snapshotBrowseUrl,
                            String html) {
        Document doc = Jsoup.parse(html, candidate.originalUrl());
        if (isBloggerDynamicViewsShell(doc)) {
            log.debug("Skipping Blogger Dynamic Views JS-only shell {}", candidate.originalUrl());
            return null;
        }

        ExtractionConfig config = blog.getExtractionConfig();
        ContentExtractor.ExtractedContent extracted =
                contentExtractor.extractFromHtml(candidate.originalUrl(), html, config, false);

        String plainText = extracted.plainText();
        String markdown = extracted.markdown();
        String excerpt = extracted.excerpt();
        int wordCount = extracted.wordCount();

        if (plainText.length() < MIN_ARTICLE_CHARS) {
            // Allow video/media pages with a full og:description, but never save a truncated meta teaser
            // from an empty or JS-rendered page as the article body.
            Element ogDesc = doc.selectFirst("meta[property=og:description], meta[name=description]");
            String desc = ogDesc != null ? contentExtractor.cleanText(ogDesc.attr("content")) : "";
            boolean truncatedTeaser = desc.endsWith("...") || desc.endsWith("…");
            boolean hasMediaEmbed = doc.selectFirst("iframe, video, audio, object, embed") != null
                    || !markdown.isBlank();
            if (desc.length() >= MIN_ARTICLE_CHARS && (!truncatedTeaser || hasMediaEmbed)) {
                plainText = desc;
                markdown = desc;
                excerpt = contentExtractor.buildExcerpt(desc);
                wordCount = contentExtractor.countWords(desc);
            } else {
                log.debug("Skipping thin/non-article Wayback page {} (truncatedTeaser={})",
                        candidate.originalUrl(), truncatedTeaser);
                return null;
            }
        }

        String title = resolveTitle(doc, blog, extracted.title());
        if (title.isBlank()) {
            return null;
        }

        OffsetDateTime publishedAt = resolvePublishedAt(doc, candidate.originalUrl(), candidate.timestamp());
        List<String> tags = extractTags(doc);
        String author = resolveAuthor(doc, blog);
        String coverImageUrl = contentExtractor.extractCoverImage(doc);
        if (coverImageUrl == null) {
            coverImageUrl = contentExtractor.extractFirstImageFromMarkdown(markdown);
        }

        return new RawPost(
                title,
                candidate.canonicalUrl(),
                snapshotBrowseUrl,
                candidate.timestamp(),
                author,
                coverImageUrl,
                publishedAt,
                excerpt,
                plainText,
                markdown,
                wordCount,
                tags
        );
    }

    private String resolveTitle(Document doc, Blog blog, String readabilityTitle) {
        for (String selector : List.of(
                "h1.single-post-title",
                "h1.entry-title",
                "h1.post-title",
                "h3.post-title",
                "h2.post-title",
                "h3.entry-title",
                "div.post h2",
                "article h1"
        )) {
            Element el = doc.selectFirst(selector);
            if (el != null) {
                String candidate = stripSiteSuffix(contentExtractor.cleanText(el.text()));
                if (!candidate.isBlank()) {
                    return candidate;
                }
            }
        }

        String siteTitle = contentExtractor.cleanText(blog.getName());
        Element ogTitle = doc.selectFirst("meta[property=og:title]");
        if (ogTitle != null) {
            String candidate = stripSiteSuffix(contentExtractor.cleanText(ogTitle.attr("content")));
            if (!candidate.isBlank() && !candidate.equalsIgnoreCase(siteTitle)
                    && !candidate.equalsIgnoreCase("Əli Novruzovun bloqu")) {
                return candidate;
            }
        }

        if (readabilityTitle != null && !readabilityTitle.isBlank()) {
            return stripSiteSuffix(contentExtractor.cleanText(readabilityTitle));
        }

        return stripSiteSuffix(contentExtractor.cleanText(doc.title()));
    }

    private String stripSiteSuffix(String title) {
        if (title == null) {
            return "";
        }
        int pipeIdx = title.indexOf(" | ");
        return pipeIdx > 0 ? contentExtractor.cleanText(title.substring(0, pipeIdx)) : title;
    }

    private String resolveAuthor(Document doc, Blog blog) {
        String blogAuthor = blog.getAuthor();
        Element metaAuthor = doc.selectFirst("meta[name=author]");
        if (metaAuthor != null) {
            String candidate = contentExtractor.resolveCanonicalAuthor(metaAuthor.attr("content"), blogAuthor);
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        for (String selector : List.of("a[rel=author]", ".meta-author a", ".entry-author a")) {
            Element el = doc.selectFirst(selector);
            if (el != null) {
                String candidate = contentExtractor.resolveCanonicalAuthor(el.text(), blogAuthor);
                if (!candidate.isBlank()) {
                    return candidate;
                }
            }
        }
        String fallback = contentExtractor.normalizeAuthor(blogAuthor);
        return fallback.isBlank() ? null : fallback;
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
        for (Element link : doc.select("a[rel=tag], a[rel='category tag']")) {
            String text = contentExtractor.cleanText(link.text());
            if (!text.isBlank() && !tags.contains(text)) {
                tags.add(text);
            }
        }
        return tags;
    }

    static boolean isBloggerDynamicViewsShell(Document doc) {
        if (doc == null) {
            return false;
        }
        // Only treat as an empty JS shell if classic article body markup is absent
        if (doc.selectFirst(".post-body, .entry-content") != null) {
            return false;
        }
        Element templateMeta = doc.selectFirst("meta[name=blogger-template]");
        if (templateMeta != null && "dynamic".equalsIgnoreCase(templateMeta.attr("content").trim())) {
            return true;
        }
        for (Element script : doc.select("script")) {
            if (script.data().contains("blogger.ui().configure().view()")) {
                return true;
            }
        }
        return false;
    }

    public record CaptureRef(String timestamp, String originalUrl) {
    }

    record CdxCandidate(String timestamp, String originalUrl, String canonicalUrl) {
    }
}

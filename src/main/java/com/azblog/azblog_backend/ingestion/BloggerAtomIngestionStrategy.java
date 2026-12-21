package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.media.AudioEmbed;
import com.azblog.azblog_backend.media.VideoEmbed;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Ingests Blogspot / Blogger blogs via the paginated Blogger JSON feed
 * ({@code /feeds/posts/default?alt=json&max-results=150&start-index=1}).
 */
@Component
public class BloggerAtomIngestionStrategy implements IngestionStrategy {

    private static final Logger log = LoggerFactory.getLogger(BloggerAtomIngestionStrategy.class);
    private static final int PAGE_SIZE = 150;
    private static final long PAGE_DELAY_MS = 350L;
    private static final Pattern BLOGGER_THUMB_SIZE = Pattern.compile("/s\\d+(?:-[a-z0-9]+)*/", Pattern.CASE_INSENSITIVE);

    private final IngestionHttpClient httpClient;
    private final ContentExtractor contentExtractor;
    private final IngestionProperties properties;
    private final ObjectMapper objectMapper;

    public BloggerAtomIngestionStrategy(IngestionHttpClient httpClient,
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
        return method == IngestMethod.BLOGGER_ATOM;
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
        String endpoint = resolveFeedEndpoint(blog);
        if (endpoint.isBlank()) {
            log.warn("Cannot resolve Blogger feed endpoint for blog '{}'", blog.getName());
            return 0;
        }

        List<String> excludePatterns = blog.getExtractionConfig() != null
                ? blog.getExtractionConfig().getExcludeUrlPatterns()
                : List.of();

        Set<String> existingDedupKeys = new HashSet<>();
        for (String existing : existingCanonicalUrls) {
            existingDedupKeys.add(UrlNormalizer.dedupKey(existing));
        }
        Set<String> seenInRun = new HashSet<>();

        int extractedCount = 0;
        int startIndex = 1;
        int pageCount = 0;

        while (maxPosts <= 0 || extractedCount < maxPosts) {
            if (pageCount > 0) {
                try {
                    Thread.sleep(PAGE_DELAY_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            pageCount++;

            String separator = endpoint.contains("?") ? "&" : "?";
            String pageUrl = endpoint + separator + "alt=json&max-results=" + PAGE_SIZE + "&start-index=" + startIndex;

            String json;
            try {
                json = httpClient.fetchUtf8(pageUrl);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                throw new IllegalStateException("Failed fetching Blogger feed " + pageUrl + ": " + e.getMessage(), e);
            }

            JsonNode root;
            try {
                root = objectMapper.readTree(json);
            } catch (Exception e) {
                throw new IllegalStateException("Invalid JSON from Blogger feed " + pageUrl + ": " + e.getMessage(), e);
            }

            JsonNode feedNode = root.path("feed");
            JsonNode entries = feedNode.path("entry");
            if (!entries.isArray() || entries.isEmpty()) {
                break;
            }
            int totalResults = parseTotalResults(feedNode);

            for (JsonNode entry : entries) {
                if (maxPosts > 0 && extractedCount >= maxPosts) {
                    break;
                }
                RawPost post = parseEntry(entry, blog, excludePatterns, existingDedupKeys, seenInRun);
                if (post != null) {
                    onPost.accept(post);
                    extractedCount++;
                }
            }

            startIndex += entries.size();
            if (totalResults > 0) {
                if (startIndex > totalResults) {
                    break;
                }
            } else if (entries.size() < PAGE_SIZE) {
                break;
            }
        }

        log.info("Blogger feed ingestion completed for '{}': {} new posts extracted across {} page(s)",
                blog.getName(), extractedCount, pageCount);
        return extractedCount;
    }

    private int parseTotalResults(JsonNode feedNode) {
        String raw = feedNode.path("openSearch$totalResults").path("$t").asString("").trim();
        if (raw.isEmpty()) {
            return -1;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public RawPost parseEntry(JsonNode entry,
                              Blog blog,
                              List<String> excludePatterns,
                              Set<String> existingDedupKeys,
                              Set<String> seenInRun) {
        String rawLink = extractAlternateLink(entry);
        if (rawLink.isBlank() || isExcluded(rawLink, excludePatterns)) {
            return null;
        }
        String canonicalUrl = UrlNormalizer.normalizeForBlog(rawLink, blog.getBaseUrl());
        if (canonicalUrl == null) {
            return null;
        }
        String dedupKey = UrlNormalizer.dedupKey(canonicalUrl);
        if (existingDedupKeys.contains(dedupKey) || !seenInRun.add(dedupKey)) {
            return null;
        }

        String rawTitle = entry.path("title").path("$t").asString("");
        String title = contentExtractor.cleanText(Jsoup.parseBodyFragment(rawTitle).text());
        if (title.isBlank()) {
            return null;
        }

        String contentHtml = entry.path("content").path("$t").asString("");
        boolean isSummaryOnly = contentHtml.isBlank();
        if (isSummaryOnly) {
            contentHtml = entry.path("summary").path("$t").asString("");
        }

        ContentExtractor.ExtractedContent extracted =
                contentExtractor.extractFromFragment(canonicalUrl, contentHtml, false);
        String coverImageUrl = resolveCoverImage(entry, contentHtml);

        if (isSummaryOnly) {
            ContentExtractor.ExtractedContent full = tryFetchFullArticle(canonicalUrl, blog);
            if (shouldPreferFullArticle(extracted, full)) {
                extracted = full;
                String fullCover = extractFirstMarkdownImage(full.markdown());
                if (fullCover != null) {
                    coverImageUrl = fullCover;
                }
            }
        }

        String author = resolveAuthor(entry, blog);
        OffsetDateTime publishedAt = resolvePublishedAt(entry);
        List<String> tags = extractTags(entry);

        return new RawPost(
                title,
                canonicalUrl,
                null,
                null,
                author,
                coverImageUrl,
                publishedAt,
                extracted.excerpt(),
                extracted.plainText(),
                extracted.markdown(),
                extracted.wordCount(),
                tags
        );
    }

    private boolean shouldPreferFullArticle(ContentExtractor.ExtractedContent summary,
                                            ContentExtractor.ExtractedContent full) {
        if (full == null || full.markdown() == null || full.markdown().isBlank()) {
            return false;
        }
        boolean fullHasMedia = full.markdown().contains("![")
                || VideoEmbed.countInMarkdown(full.markdown()) > 0
                || AudioEmbed.countInMarkdown(full.markdown()) > 0;
        if (full.wordCount() >= summary.wordCount() && (full.wordCount() > 0 || fullHasMedia)) {
            return true;
        }
        boolean summaryHasMedia = summary.markdown() != null
                && (summary.markdown().contains("![")
                || VideoEmbed.countInMarkdown(summary.markdown()) > 0
                || AudioEmbed.countInMarkdown(summary.markdown()) > 0);
        return fullHasMedia && !summaryHasMedia && full.wordCount() >= summary.wordCount() / 2;
    }

    private ContentExtractor.ExtractedContent tryFetchFullArticle(String canonicalUrl, Blog blog) {
        try {
            Thread.sleep(120L);
            String pageHtml = httpClient.fetchUtf8(canonicalUrl);
            if (pageHtml == null || pageHtml.isBlank()) {
                return null;
            }
            return contentExtractor.extractFromHtml(canonicalUrl, pageHtml, blog.getExtractionConfig(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.debug("Full-page fetch fallback failed for short-feed post {}: {}", canonicalUrl, e.getMessage());
            return null;
        }
    }

    private String extractFirstMarkdownImage(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return null;
        }
        java.util.regex.Matcher m = Pattern.compile("!\\[[^\\]]*\\]\\((https?://[^\\s)]+)").matcher(markdown);
        while (m.find()) {
            String url = m.group(1);
            if (contentExtractor.isUsableImageUrl(url)) {
                return url;
            }
        }
        return null;
    }

    private String resolveFeedEndpoint(Blog blog) {
        if (blog.getFeedUrl() != null && !blog.getFeedUrl().isBlank()) {
            return blog.getFeedUrl().trim().replaceAll("\\?.*$", "");
        }
        if (blog.getBaseUrl() == null || blog.getBaseUrl().isBlank()) {
            return "";
        }
        String base = blog.getBaseUrl().trim().replaceAll("/+$", "");
        return base + "/feeds/posts/default";
    }

    private String extractAlternateLink(JsonNode entry) {
        JsonNode links = entry.path("link");
        if (!links.isArray()) {
            return "";
        }
        for (JsonNode link : links) {
            if ("alternate".equalsIgnoreCase(link.path("rel").asString(""))) {
                String href = link.path("href").asString("").trim();
                if (!href.isBlank()) {
                    return href;
                }
            }
        }
        return "";
    }

    private boolean isExcluded(String url, List<String> excludePatterns) {
        if (excludePatterns == null || excludePatterns.isEmpty()) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        for (String pattern : excludePatterns) {
            if (pattern != null && !pattern.isBlank() && lower.contains(pattern.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private String resolveAuthor(JsonNode entry, Blog blog) {
        JsonNode authors = entry.path("author");
        String rawName = (authors.isArray() && !authors.isEmpty())
                ? authors.get(0).path("name").path("$t").asString("")
                : "";
        String resolved = contentExtractor.resolveCanonicalAuthor(rawName, blog.getAuthor());
        return resolved.isBlank() ? null : resolved;
    }

    private String resolveCoverImage(JsonNode entry, String contentHtml) {
        String firstContentImage = contentExtractor.extractFirstImageFromFragment(contentHtml);
        if (firstContentImage != null) {
            return firstContentImage;
        }
        String thumb = entry.path("media$thumbnail").path("url").asString("").trim();
        if (!thumb.isBlank()) {
            String upgraded = BLOGGER_THUMB_SIZE.matcher(thumb).replaceFirst("/s1200/");
            if (contentExtractor.isUsableImageUrl(upgraded)) {
                return upgraded;
            }
            if (contentExtractor.isUsableImageUrl(thumb)) {
                return thumb;
            }
        }
        return null;
    }

    private OffsetDateTime resolvePublishedAt(JsonNode entry) {
        for (String field : List.of("published", "updated")) {
            String raw = entry.path(field).path("$t").asString("").trim();
            if (!raw.isBlank()) {
                try {
                    return OffsetDateTime.parse(raw);
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private List<String> extractTags(JsonNode entry) {
        List<String> tags = new ArrayList<>();
        JsonNode categories = entry.path("category");
        if (categories.isArray()) {
            for (JsonNode cat : categories) {
                String term = contentExtractor.cleanText(cat.path("term").asString(""));
                if (!term.isBlank() && !tags.contains(term)) {
                    tags.add(term);
                }
            }
        }
        return tags;
    }
}

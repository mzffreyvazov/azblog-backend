package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.IngestMethod;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Ingests {@code *.wordpress.com} blogs via the public WordPress.com REST API v1.1
 * ({@code https://public-api.wordpress.com/rest/v1.1/sites/{host}/posts/?number=100}).
 */
@Component
public class WordPressComApiIngestionStrategy implements IngestionStrategy {

    private static final Logger log = LoggerFactory.getLogger(WordPressComApiIngestionStrategy.class);
    private static final int PAGE_SIZE = 100;
    private static final long PAGE_DELAY_MS = 350L;

    private final IngestionHttpClient httpClient;
    private final ContentExtractor contentExtractor;
    private final IngestionProperties properties;
    private final ObjectMapper objectMapper;

    public WordPressComApiIngestionStrategy(IngestionHttpClient httpClient,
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
        return method == IngestMethod.WORDPRESS_COM_API;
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
        String endpoint = resolveApiEndpoint(blog);
        if (endpoint.isBlank()) {
            log.warn("Cannot resolve WordPress.com API endpoint for blog '{}'", blog.getName());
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
        String nextPageHandle = null;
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
            String pageUrl = endpoint + separator + "number=" + PAGE_SIZE
                    + (nextPageHandle != null && !nextPageHandle.isBlank()
                    ? "&page_handle=" + URLEncoder.encode(nextPageHandle, StandardCharsets.UTF_8)
                    : "");

            String json;
            try {
                json = httpClient.fetchUtf8(pageUrl);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                throw new IllegalStateException("Failed fetching WordPress.com API page " + pageUrl + ": " + e.getMessage(), e);
            }

            JsonNode root;
            try {
                root = objectMapper.readTree(json);
            } catch (Exception e) {
                throw new IllegalStateException("Invalid JSON from WordPress.com API " + pageUrl + ": " + e.getMessage(), e);
            }

            JsonNode posts = root.path("posts");
            if (!posts.isArray() || posts.isEmpty()) {
                break;
            }

            for (JsonNode item : posts) {
                if (maxPosts > 0 && extractedCount >= maxPosts) {
                    break;
                }
                RawPost post = parsePost(item, blog, excludePatterns, existingDedupKeys, seenInRun);
                if (post != null) {
                    onPost.accept(post);
                    extractedCount++;
                }
            }

            nextPageHandle = root.path("meta").path("next_page").asString("");
            if (nextPageHandle.isBlank()) {
                break;
            }
        }

        log.info("WordPress.com API ingestion completed for '{}': {} new posts extracted across {} page(s)",
                blog.getName(), extractedCount, pageCount);
        return extractedCount;
    }

    public RawPost parsePost(JsonNode item,
                             Blog blog,
                             List<String> excludePatterns,
                             Set<String> existingDedupKeys,
                             Set<String> seenInRun) {
        String rawLink = item.path("URL").asString("");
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

        String rawTitle = item.path("title").asString("");
        String title = contentExtractor.cleanText(Jsoup.parseBodyFragment(rawTitle).text());
        if (title.isBlank()) {
            return null;
        }

        String contentHtml = item.path("content").asString("");
        String excerptHtml = item.path("excerpt").asString("");
        ContentExtractor.ExtractedContent extracted =
                contentExtractor.extractFromFragment(canonicalUrl, contentHtml, false);

        String plainText = extracted.plainText();
        String bodyMarkdown = extracted.markdown();
        String excerpt = extracted.excerpt();
        int wordCount = extracted.wordCount();

        if (excerpt.isBlank() && !excerptHtml.isBlank()) {
            ContentExtractor.ExtractedContent excerptExtracted =
                    contentExtractor.extractFromFragment(canonicalUrl, excerptHtml, false);
            excerpt = excerptExtracted.excerpt();
            if (plainText.isBlank()) {
                plainText = excerptExtracted.plainText();
                bodyMarkdown = excerptExtracted.markdown();
                wordCount = excerptExtracted.wordCount();
            }
        }

        String author = resolveAuthor(item, blog);
        String coverImageUrl = resolveCoverImage(item, contentHtml);
        OffsetDateTime publishedAt = resolvePublishedAt(item);
        List<String> tags = extractTags(item);

        return new RawPost(
                title,
                canonicalUrl,
                null,
                null,
                author,
                coverImageUrl,
                publishedAt,
                excerpt,
                plainText,
                bodyMarkdown,
                wordCount,
                tags
        );
    }

    private String resolveApiEndpoint(Blog blog) {
        if (blog.getFeedUrl() != null && blog.getFeedUrl().contains("public-api.wordpress.com")) {
            return blog.getFeedUrl().trim();
        }
        String host = UrlNormalizer.extractHost(blog.getBaseUrl());
        if (host.isBlank()) {
            return "";
        }
        return "https://public-api.wordpress.com/rest/v1.1/sites/" + host + "/posts/";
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

    private String resolveAuthor(JsonNode item, Blog blog) {
        String resolved = contentExtractor.resolveCanonicalAuthor(
                item.path("author").path("name").asString(""), blog.getAuthor());
        return resolved.isBlank() ? null : resolved;
    }

    private String resolveCoverImage(JsonNode item, String contentHtml) {
        String featured = item.path("featured_image").asString("").trim();
        if (contentExtractor.isUsableImageUrl(featured)) {
            return featured;
        }
        String thumb = item.path("post_thumbnail").path("URL").asString("").trim();
        if (contentExtractor.isUsableImageUrl(thumb)) {
            return thumb;
        }
        return contentExtractor.extractFirstImageFromFragment(contentHtml);
    }

    private OffsetDateTime resolvePublishedAt(JsonNode item) {
        String dateStr = item.path("date").asString("").trim();
        if (!dateStr.isBlank()) {
            try {
                return OffsetDateTime.parse(dateStr);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private List<String> extractTags(JsonNode item) {
        List<String> tags = new ArrayList<>();
        collectTermNames(item.path("categories"), tags, true);
        collectTermNames(item.path("tags"), tags, false);
        return tags;
    }

    private void collectTermNames(JsonNode termMap, List<String> tags, boolean skipUncategorized) {
        if (termMap == null || !termMap.isObject()) {
            return;
        }
        for (JsonNode term : termMap) {
            String name = contentExtractor.cleanText(term.path("name").asString(""));
            if (name.isBlank()) {
                continue;
            }
            if (skipUncategorized && "uncategorized".equalsIgnoreCase(name)) {
                continue;
            }
            if (!tags.contains(name)) {
                tags.add(name);
            }
        }
    }
}

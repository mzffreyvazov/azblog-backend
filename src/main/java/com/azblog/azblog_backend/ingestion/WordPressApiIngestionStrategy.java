package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.IngestMethod;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Ingests WordPress-backed blogs via the paginated WordPress REST API ({@code /wp-json/wp/v2/posts}),
 * supporting historical backfills with embedded cover images, authors, and categories/tags.
 */
@Component
public class WordPressApiIngestionStrategy implements IngestionStrategy {

    private static final Logger log = LoggerFactory.getLogger(WordPressApiIngestionStrategy.class);
    private static final int PAGE_SIZE = 50;
    private static final long PAGE_DELAY_MS = 350L;

    private final IngestionHttpClient httpClient;
    private final ContentExtractor contentExtractor;
    private final IngestionProperties properties;
    private final ObjectMapper objectMapper;

    public WordPressApiIngestionStrategy(IngestionHttpClient httpClient,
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
        return method == IngestMethod.WORDPRESS_API;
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
            log.warn("Cannot resolve WordPress API endpoint for blog '{}'", blog.getName());
            return 0;
        }

        List<String> excludePatterns = blog.getExtractionConfig() != null
                ? blog.getExtractionConfig().getExcludeUrlPatterns()
                : List.of();

        Set<String> seenInRun = new HashSet<>();
        int extractedCount = 0;
        int page = 1;

        while (maxPosts <= 0 || extractedCount < maxPosts) {
            if (page > 1) {
                try {
                    Thread.sleep(PAGE_DELAY_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            String separator = endpoint.contains("?") ? "&" : "?";
            String pageUrl = endpoint + separator + "per_page=" + PAGE_SIZE + "&page=" + page + "&_embed=1";

            String json;
            try {
                json = httpClient.fetchUtf8(pageUrl);
            } catch (IOException e) {
                if (e.getMessage() != null && (e.getMessage().contains("HTTP 400") || e.getMessage().contains("HTTP 404"))) {
                    log.info("Reached end of WordPress API pages for '{}' at page {}", blog.getName(), page);
                    break;
                }
                throw new IllegalStateException("Failed fetching WordPress API page " + pageUrl + ": " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }

            JsonNode root;
            try {
                root = objectMapper.readTree(json);
            } catch (Exception e) {
                throw new IllegalStateException("Invalid JSON from WordPress API " + pageUrl + ": " + e.getMessage(), e);
            }

            if (!root.isArray() || root.isEmpty()) {
                break;
            }

            for (JsonNode item : root) {
                if (maxPosts > 0 && extractedCount >= maxPosts) {
                    break;
                }
                RawPost post = parsePost(item, blog, excludePatterns, existingCanonicalUrls, seenInRun);
                if (post != null) {
                    onPost.accept(post);
                    extractedCount++;
                }
            }

            if (root.size() < PAGE_SIZE) {
                break;
            }
            page++;
        }

        log.info("WordPress API ingestion completed for '{}': {} new posts extracted across {} page(s)",
                blog.getName(), extractedCount, page);
        return extractedCount;
    }

    public RawPost parsePost(JsonNode item,
                      Blog blog,
                      List<String> excludePatterns,
                      Set<String> existingCanonicalUrls,
                      Set<String> seenInRun) {
        String rawLink = item.path("link").asString("");
        if (rawLink.isBlank() || isExcluded(rawLink, excludePatterns)) {
            return null;
        }
        String canonicalUrl = UrlNormalizer.normalize(rawLink);
        if (canonicalUrl == null || existingCanonicalUrls.contains(canonicalUrl) || !seenInRun.add(canonicalUrl)) {
            return null;
        }

        String renderedTitle = item.path("title").path("rendered").asString("");
        String title = contentExtractor.cleanText(Jsoup.parseBodyFragment(renderedTitle).text());
        if (title.isBlank()) {
            return null;
        }

        String contentHtml = item.path("content").path("rendered").asString("");
        String excerptHtml = item.path("excerpt").path("rendered").asString("");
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
        if (blog.getFeedUrl() != null && blog.getFeedUrl().contains("/wp-json/")) {
            return blog.getFeedUrl().trim();
        }
        if (blog.getBaseUrl() == null || blog.getBaseUrl().isBlank()) {
            return "";
        }
        String base = blog.getBaseUrl().trim().replaceAll("/+$", "");
        return base + "/wp-json/wp/v2/posts";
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
        JsonNode embeddedAuthors = item.path("_embedded").path("author");
        if (embeddedAuthors.isArray() && !embeddedAuthors.isEmpty()) {
            JsonNode first = embeddedAuthors.get(0);
            if (!first.has("code")) {
                String name = contentExtractor.normalizeAuthor(first.path("name").asString(""));
                if (!name.isBlank()) {
                    return name;
                }
            }
        }

        String yoastAuthor = contentExtractor.normalizeAuthor(item.path("yoast_head_json").path("author").asString(""));
        if (!yoastAuthor.isBlank()) {
            return yoastAuthor;
        }
        return blog.getAuthor();
    }

    private String resolveCoverImage(JsonNode item, String contentHtml) {
        JsonNode featuredMedia = item.path("_embedded").path("wp:featuredmedia");
        if (featuredMedia.isArray() && !featuredMedia.isEmpty()) {
            String sourceUrl = featuredMedia.get(0).path("source_url").asString("");
            if (contentExtractor.isUsableImageUrl(sourceUrl)) {
                return sourceUrl;
            }
        }

        JsonNode ogImages = item.path("yoast_head_json").path("og_image");
        if (ogImages.isArray() && !ogImages.isEmpty()) {
            String url = ogImages.get(0).path("url").asString("");
            if (contentExtractor.isUsableImageUrl(url)) {
                return url;
            }
        }

        String jetpackUrl = item.path("jetpack_featured_media_url").asString("");
        if (contentExtractor.isUsableImageUrl(jetpackUrl)) {
            return jetpackUrl;
        }

        return contentExtractor.extractFirstImageFromFragment(contentHtml);
    }

    private OffsetDateTime resolvePublishedAt(JsonNode item) {
        String dateGmt = item.path("date_gmt").asString("");
        if (!dateGmt.isBlank()) {
            try {
                return LocalDateTime.parse(dateGmt.trim()).atOffset(ZoneOffset.UTC);
            } catch (Exception ignored) {
            }
        }
        String date = item.path("date").asString("");
        if (!date.isBlank()) {
            try {
                return LocalDateTime.parse(date.trim()).atOffset(ZoneOffset.UTC);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private List<String> extractTags(JsonNode item) {
        List<String> tags = new ArrayList<>();
        JsonNode termGroups = item.path("_embedded").path("wp:term");
        if (termGroups.isArray()) {
            for (JsonNode group : termGroups) {
                if (!group.isArray()) {
                    continue;
                }
                for (JsonNode term : group) {
                    String name = contentExtractor.cleanText(term.path("name").asString(""));
                    if (!name.isBlank() && !tags.contains(name)) {
                        tags.add(name);
                    }
                }
            }
        }
        return tags;
    }
}

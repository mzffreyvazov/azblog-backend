package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.rometools.modules.mediarss.MediaEntryModule;
import com.rometools.modules.mediarss.types.MediaContent;
import com.rometools.modules.mediarss.types.Thumbnail;
import com.rometools.rome.feed.module.DCModule;
import com.rometools.rome.feed.synd.SyndCategory;
import com.rometools.rome.feed.synd.SyndContent;
import com.rometools.rome.feed.synd.SyndEnclosure;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.io.SyndFeedInput;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.StringReader;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Ingests active blogs via RSS/Atom feeds parsed with ROME and enriched via Readability4J/Jsoup.
 */
@Component
public class RssIngestionStrategy implements IngestionStrategy {

    private static final Logger log = LoggerFactory.getLogger(RssIngestionStrategy.class);
    private static final int MIN_RSS_CONTENT_CHARS = 400;

    private final IngestionHttpClient httpClient;
    private final ContentExtractor contentExtractor;
    private final IngestionProperties properties;

    public RssIngestionStrategy(IngestionHttpClient httpClient,
                                ContentExtractor contentExtractor,
                                IngestionProperties properties) {
        this.httpClient = httpClient;
        this.contentExtractor = contentExtractor;
        this.properties = properties;
    }

    @Override
    public boolean supports(IngestMethod method) {
        return method == IngestMethod.RSS;
    }

    @Override
    public List<RawPost> fetch(Blog blog, Set<String> existingCanonicalUrls) {
        String feedUrl = blog.getFeedUrl();
        if (feedUrl == null || feedUrl.isBlank()) {
            log.warn("Blog '{}' has no feedUrl configured", blog.getName());
            return List.of();
        }

        SyndFeed feed;
        try {
            String xml = httpClient.fetchUtf8(feedUrl);
            feed = new SyndFeedInput().build(new StringReader(xml));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to fetch/parse RSS feed " + feedUrl + ": " + e.getMessage(), e);
        }

        List<RawPost> results = new ArrayList<>();
        Set<String> seenInRun = new HashSet<>();
        int maxPosts = properties.getMaxPostsPerRun();

        for (SyndEntry entry : feed.getEntries()) {
            if (maxPosts > 0 && results.size() >= maxPosts) {
                break;
            }
            String rawLink = entry.getLink() != null ? entry.getLink() : entry.getUri();
            if (rawLink == null || rawLink.isBlank()) {
                continue;
            }
            String canonicalUrl = UrlNormalizer.normalize(rawLink);
            if (canonicalUrl == null || existingCanonicalUrls.contains(canonicalUrl) || !seenInRun.add(canonicalUrl)) {
                continue;
            }

            String title = contentExtractor.cleanText(entry.getTitle());
            if (title.isBlank()) {
                continue;
            }

            String rssHtml = extractRssHtml(entry);
            ContentExtractor.ExtractedContent extracted =
                    contentExtractor.extractFromFragment(canonicalUrl, rssHtml, false);

            String coverImageUrl = extractCoverImageFromEntry(entry, rssHtml);
            String plainText = extracted.plainText();
            String bodyMarkdown = extracted.markdown();
            String excerpt = extracted.excerpt();
            int wordCount = extracted.wordCount();

            if (coverImageUrl == null || plainText.length() < MIN_RSS_CONTENT_CHARS) {
                try {
                    String pageHtml = httpClient.fetchUtf8(canonicalUrl);
                    Document pageDoc = Jsoup.parse(pageHtml, canonicalUrl);
                    if (coverImageUrl == null) {
                        coverImageUrl = contentExtractor.extractCoverImage(pageDoc);
                    }
                    if (plainText.length() < MIN_RSS_CONTENT_CHARS) {
                        ContentExtractor.ExtractedContent pageExtracted = contentExtractor.extractFromHtml(
                                canonicalUrl, pageHtml, blog.getExtractionConfig(), false);
                        if (pageExtracted.plainText().length() > plainText.length()) {
                            plainText = pageExtracted.plainText();
                            bodyMarkdown = pageExtracted.markdown();
                            excerpt = pageExtracted.excerpt();
                            wordCount = pageExtracted.wordCount();
                        }
                    }
                } catch (Exception e) {
                    log.debug("Could not enrich RSS post '{}' from article page: {}", canonicalUrl, e.getMessage());
                }
            }

            String author = resolveAuthor(entry, blog);
            OffsetDateTime publishedAt = resolvePublishedAt(entry);
            List<String> tags = extractTags(entry);

            results.add(new RawPost(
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
            ));
        }

        return results;
    }

    private String extractRssHtml(SyndEntry entry) {
        if (entry.getContents() != null && !entry.getContents().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (SyndContent content : entry.getContents()) {
                if (content.getValue() != null) {
                    sb.append(content.getValue()).append("\n");
                }
            }
            if (!sb.isEmpty()) {
                return sb.toString();
            }
        }
        return entry.getDescription() != null && entry.getDescription().getValue() != null
                ? entry.getDescription().getValue()
                : "";
    }

    private String extractCoverImageFromEntry(SyndEntry entry, String rssHtml) {
        if (entry.getModule(MediaEntryModule.URI) instanceof MediaEntryModule media) {
            if (media.getMediaContents() != null) {
                for (MediaContent mc : media.getMediaContents()) {
                    if (mc.getReference() != null) {
                        String url = mc.getReference().toString();
                        if (contentExtractor.isUsableImageUrl(url)) {
                            return url;
                        }
                    }
                }
            }
            if (media.getMetadata() != null && media.getMetadata().getThumbnail() != null) {
                for (Thumbnail thumb : media.getMetadata().getThumbnail()) {
                    if (thumb.getUrl() != null) {
                        String url = thumb.getUrl().toString();
                        if (contentExtractor.isUsableImageUrl(url)) {
                            return url;
                        }
                    }
                }
            }
        }

        if (entry.getEnclosures() != null) {
            for (SyndEnclosure enclosure : entry.getEnclosures()) {
                String type = enclosure.getType() != null ? enclosure.getType().toLowerCase(Locale.ROOT) : "";
                if ((type.startsWith("image/") || type.isEmpty())
                        && contentExtractor.isUsableImageUrl(enclosure.getUrl())) {
                    return enclosure.getUrl();
                }
            }
        }

        return contentExtractor.extractFirstImageFromFragment(rssHtml);
    }

    private String resolveAuthor(SyndEntry entry, Blog blog) {
        String author = contentExtractor.normalizeAuthor(entry.getAuthor());
        if (!author.isBlank()) {
            return author;
        }
        if (entry.getModule(DCModule.URI) instanceof DCModule dc) {
            String creator = contentExtractor.normalizeAuthor(dc.getCreator());
            if (!creator.isBlank()) {
                return creator;
            }
        }
        return blog.getAuthor();
    }

    private OffsetDateTime resolvePublishedAt(SyndEntry entry) {
        Date date = entry.getPublishedDate() != null ? entry.getPublishedDate() : entry.getUpdatedDate();
        if (date == null) {
            return null;
        }
        return date.toInstant().atOffset(ZoneOffset.UTC);
    }

    private List<String> extractTags(SyndEntry entry) {
        if (entry.getCategories() == null || entry.getCategories().isEmpty()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (SyndCategory cat : entry.getCategories()) {
            String name = contentExtractor.cleanText(cat.getName());
            if (!name.isBlank() && !tags.contains(name)) {
                tags.add(name);
            }
        }
        return tags;
    }
}

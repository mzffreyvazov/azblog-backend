package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import com.azblog.azblog_backend.post.FeedQueryRepository;
import com.azblog.azblog_backend.post.TopicRef;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * Generates cached {@code /sitemap.xml} and public {@code /feed.xml} documents without loading {@code posts.raw_text}.
 */
@Service
public class SeoFeedService {

    private static final int RSS_ITEM_LIMIT = 50;
    private static final String FEED_TITLE = "azblog — Azərbaycan bloq kataloqu və arxivi";
    private static final String FEED_DESCRIPTION =
            "Müstəqil Azərbaycan bloqları kataloqu və rəqəmsal arxivi: seçilmiş yazılar, mövzular, müəllif profilləri və tarixi güzgülər.";
    private static final DateTimeFormatter RFC_1123 = DateTimeFormatter.RFC_1123_DATE_TIME;

    private final FeedQueryRepository feedQueryRepository;
    private final TopicService topicService;

    public SeoFeedService(FeedQueryRepository feedQueryRepository, TopicService topicService) {
        this.feedQueryRepository = feedQueryRepository;
        this.topicService = topicService;
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CacheConfig.SITEMAP_XML, key = "#origin")
    public String generateSitemapXml(String origin) {
        String baseOrigin = normalizeOrigin(origin);
        List<FeedQueryRepository.SitemapAuthorRow> authors = feedQueryRepository.findSitemapAuthors();
        List<FeedQueryRepository.SitemapPostRow> posts = feedQueryRepository.findSitemapMirroredPosts();

        OffsetDateTime latestAuthorMod = latestTimestamp(authors.stream()
                .map(FeedQueryRepository.SitemapAuthorRow::lastModified)
                .toList());
        OffsetDateTime latestPostMod = latestTimestamp(posts.stream()
                .map(FeedQueryRepository.SitemapPostRow::lastModified)
                .toList());
        OffsetDateTime siteMod = maxTimestamp(latestPostMod, latestAuthorMod);

        StringBuilder xml = new StringBuilder(4096);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");

        appendSitemapUrl(xml, baseOrigin + "/", siteMod);
        appendSitemapUrl(xml, baseOrigin + "/authors", latestAuthorMod);

        for (FeedQueryRepository.SitemapAuthorRow author : authors) {
            String encodedSlug = UriUtils.encodePathSegment(author.slug(), StandardCharsets.UTF_8);
            appendSitemapUrl(xml, baseOrigin + "/authors/" + encodedSlug, author.lastModified());
        }

        for (FeedQueryRepository.SitemapPostRow post : posts) {
            appendSitemapUrl(xml, baseOrigin + "/posts/" + post.id(), post.lastModified());
        }

        xml.append("</urlset>\n");
        return xml.toString();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CacheConfig.RSS_FEED_XML, key = "#origin")
    public String generateRssFeedXml(String origin) {
        String baseOrigin = normalizeOrigin(origin);
        List<FeedQueryRepository.RssFeedPostRow> posts = feedQueryRepository.findRecentPublicPostsForRss(RSS_ITEM_LIMIT);
        List<Long> postIds = posts.stream().map(FeedQueryRepository.RssFeedPostRow::id).toList();
        Map<Long, List<TopicRef>> topicsByPostId = topicService.getTopicAssignmentsByPostIds(postIds).topicsByPostId();

        OffsetDateTime buildTime = posts.isEmpty()
                ? OffsetDateTime.now(ZoneOffset.UTC)
                : latestTimestamp(posts.stream().map(FeedQueryRepository.RssFeedPostRow::pubDate).toList());
        if (buildTime == null) {
            buildTime = OffsetDateTime.now(ZoneOffset.UTC);
        }

        StringBuilder xml = new StringBuilder(8192);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<rss version=\"2.0\" xmlns:atom=\"http://www.w3.org/2005/Atom\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n");
        xml.append("  <channel>\n");
        xml.append("    <title>").append(escapeXml(FEED_TITLE)).append("</title>\n");
        xml.append("    <link>").append(escapeXml(baseOrigin + "/")).append("</link>\n");
        xml.append("    <description>").append(escapeXml(FEED_DESCRIPTION)).append("</description>\n");
        xml.append("    <language>az</language>\n");
        xml.append("    <atom:link href=\"").append(escapeXml(baseOrigin + "/feed.xml"))
                .append("\" rel=\"self\" type=\"application/rss+xml\"/>\n");
        xml.append("    <lastBuildDate>").append(formatRfc1123(buildTime)).append("</lastBuildDate>\n");

        for (FeedQueryRepository.RssFeedPostRow post : posts) {
            boolean isMirrored = post.effectiveHostingMode() == HostingMode.ARCHIVED_MIRROR;
            String itemLink;
            if (isMirrored) {
                itemLink = baseOrigin + "/posts/" + post.id();
            } else if (UrlNormalizer.isHttpUrl(post.canonicalUrl())) {
                itemLink = post.canonicalUrl().trim();
            } else {
                itemLink = baseOrigin + "/";
            }

            String description = (post.excerpt() != null && !post.excerpt().isBlank())
                    ? post.excerpt().trim()
                    : (post.displayAuthor() + " — " + (post.blogName() != null ? post.blogName() : ""));

            xml.append("    <item>\n");
            xml.append("      <title>").append(escapeXml(post.title())).append("</title>\n");
            xml.append("      <link>").append(escapeXml(itemLink)).append("</link>\n");
            if (isMirrored) {
                xml.append("      <guid isPermaLink=\"true\">").append(escapeXml(itemLink)).append("</guid>\n");
            } else {
                xml.append("      <guid isPermaLink=\"false\">azblog:post:").append(post.id()).append("</guid>\n");
            }
            if (post.pubDate() != null) {
                xml.append("      <pubDate>").append(formatRfc1123(post.pubDate())).append("</pubDate>\n");
            }
            if (post.displayAuthor() != null && !post.displayAuthor().isBlank()) {
                xml.append("      <dc:creator>").append(escapeXml(post.displayAuthor())).append("</dc:creator>\n");
            }
            xml.append("      <description>").append(escapeXml(description)).append("</description>\n");
            for (TopicRef topic : topicsByPostId.getOrDefault(post.id(), List.of())) {
                if (topic.nameAz() != null && !topic.nameAz().isBlank()) {
                    xml.append("      <category>").append(escapeXml(topic.nameAz())).append("</category>\n");
                }
            }
            xml.append("    </item>\n");
        }

        xml.append("  </channel>\n");
        xml.append("</rss>\n");
        return xml.toString();
    }

    private static void appendSitemapUrl(StringBuilder xml, String loc, OffsetDateTime lastModified) {
        xml.append("  <url>\n");
        xml.append("    <loc>").append(escapeXml(loc)).append("</loc>\n");
        if (lastModified != null) {
            String iso = DateTimeFormatter.ISO_INSTANT.format(lastModified.toInstant().truncatedTo(ChronoUnit.SECONDS));
            xml.append("    <lastmod>").append(iso).append("</lastmod>\n");
        }
        xml.append("  </url>\n");
    }

    private static String normalizeOrigin(String origin) {
        if (origin == null || origin.isBlank()) {
            return "";
        }
        String trimmed = origin.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static OffsetDateTime latestTimestamp(List<OffsetDateTime> timestamps) {
        OffsetDateTime best = null;
        for (OffsetDateTime ts : timestamps) {
            best = maxTimestamp(best, ts);
        }
        return best;
    }

    private static OffsetDateTime maxTimestamp(OffsetDateTime a, OffsetDateTime b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }

    private static String formatRfc1123(OffsetDateTime dt) {
        return RFC_1123.format(dt.withOffsetSameInstant(ZoneOffset.UTC));
    }

    static String escapeXml(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            // Strip illegal XML 1.0 control characters so scraped text can never break XML parsing.
            if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') {
                continue;
            }
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}

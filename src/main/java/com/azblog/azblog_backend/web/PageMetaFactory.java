package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.HostingProperties;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.Topic;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * Builds canonical, OpenGraph, Twitter Card, and robots metadata for public and editorial pages.
 */
@Component
public class PageMetaFactory {

    private static final String DEFAULT_FEED_TITLE = "azblog — Azərbaycan bloq kataloqu və arxivi";
    private static final String DEFAULT_FEED_DESCRIPTION =
            "Müstəqil Azərbaycan bloqları kataloqu və rəqəmsal arxivi: seçilmiş yazılar, mövzular, müəllif profilləri və tarixi güzgülər.";
    private static final int MAX_DESCRIPTION_CHARS = 190;

    private final HostingProperties hostingProperties;
    private final PlaceholderBannerService placeholderBannerService;

    public PageMetaFactory(HostingProperties hostingProperties,
                           PlaceholderBannerService placeholderBannerService) {
        this.hostingProperties = hostingProperties;
        this.placeholderBannerService = placeholderBannerService;
    }

    public String resolveBaseOrigin(HttpServletRequest request) {
        String configured = hostingProperties.getPublicBaseUrl();
        if (configured != null && !configured.isBlank()) {
            String trimmed = configured.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return ServletUriComponentsBuilder.fromRequestUri(request)
                .replacePath(null)
                .replaceQuery(null)
                .build()
                .toUriString();
    }

    public String toAbsoluteUrl(String origin, String pathOrUrl) {
        if (pathOrUrl == null || pathOrUrl.isBlank()) {
            return null;
        }
        String trimmed = pathOrUrl.trim();
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return trimmed;
        }
        if (origin == null || origin.isBlank()) {
            return trimmed;
        }
        String cleanPath = trimmed.startsWith("/") ? trimmed : "/" + trimmed;
        return origin + cleanPath;
    }

    public String cleanDescription(String candidate, String fallback, int maxChars) {
        String text = collapseWhitespace(candidate);
        if (text.isEmpty()) {
            text = collapseWhitespace(fallback);
        }
        if (text.isEmpty()) {
            return "";
        }
        int limit = Math.max(40, maxChars);
        if (text.length() <= limit) {
            return text;
        }
        int cut = text.lastIndexOf(' ', limit);
        if (cut < limit / 2) {
            cut = limit;
        }
        return text.substring(0, cut).trim() + "…";
    }

    public PageMeta forFeed(HttpServletRequest request,
                            String activeMode,
                            String activeSource,
                            String activeSourceName,
                            String activeTopic,
                            String activeTopicName,
                            String activeAuthor,
                            String activeAuthorName,
                            String query,
                            int page) {
        String origin = resolveBaseOrigin(request);
        String cleanQuery = query != null ? query.trim() : "";
        boolean hasQuery = !cleanQuery.isEmpty();

        String title = DEFAULT_FEED_TITLE;
        String description = DEFAULT_FEED_DESCRIPTION;

        if (hasQuery) {
            title = "Axtarış: “" + cleanQuery + "” — azblog";
            description = "“" + cleanQuery + "” sorğusu üzrə Azərbaycan bloq arxivində axtarış nəticələri.";
        } else if (activeTopic != null && !activeTopic.isBlank()) {
            String topicLabel = (activeTopicName != null && !activeTopicName.isBlank()) ? activeTopicName : activeTopic;
            title = topicLabel + " — azblog";
            description = topicLabel + " mövzusunda seçilmiş Azərbaycan bloq yazıları və arxiv materialları.";
        } else if (activeAuthor != null && !activeAuthor.isBlank()) {
            String authorLabel = (activeAuthorName != null && !activeAuthorName.isBlank()) ? activeAuthorName : activeAuthor;
            title = authorLabel + " — azblog";
            description = authorLabel + " müəllifinin azblog kataloqunda dərc olunmuş yazıları.";
        } else if (activeSource != null && !activeSource.isBlank()) {
            String sourceLabel = (activeSourceName != null && !activeSourceName.isBlank()) ? activeSourceName : activeSource;
            title = sourceLabel + " — azblog";
            description = sourceLabel + " mənbəyindən seçilmiş yazılar və arxiv nüsxələri.";
        } else if ("active".equals(activeMode)) {
            title = "Aktiv bloqlar — azblog";
            description = "Hal-hazırda fəal olan müstəqil Azərbaycan bloqlarından seçilmiş yazılar.";
        } else if ("archive".equals(activeMode)) {
            title = "Arxiv güzgülər — azblog";
            description = "Tarixi və artıq əlçatan olmayan Azərbaycan bloqlarının yerli rəqəmsal arxivi.";
        }

        StringBuilder canonical = new StringBuilder(origin).append('/');
        boolean hasQueryParam = false;
        if (activeMode != null && !activeMode.isBlank() && !"all".equals(activeMode)) {
            hasQueryParam = appendQueryParam(canonical, hasQueryParam, "mode", activeMode);
        }
        if (activeSource != null && !activeSource.isBlank()) {
            hasQueryParam = appendQueryParam(canonical, hasQueryParam, "source", activeSource);
        }
        if (activeTopic != null && !activeTopic.isBlank()) {
            hasQueryParam = appendQueryParam(canonical, hasQueryParam, "topic", activeTopic);
        }
        if (activeAuthor != null && !activeAuthor.isBlank()) {
            hasQueryParam = appendQueryParam(canonical, hasQueryParam, "author", activeAuthor);
        }
        if (hasQuery) {
            hasQueryParam = appendQueryParam(canonical, hasQueryParam, "q", cleanQuery);
        }
        if (page > 1) {
            appendQueryParam(canonical, hasQueryParam, "page", String.valueOf(page));
        }

        String defaultImg = defaultImageUrl(origin);
        return new PageMeta(
                title,
                cleanDescription(description, DEFAULT_FEED_DESCRIPTION, MAX_DESCRIPTION_CHARS),
                canonical.toString(),
                "website",
                defaultImg,
                "azblog — Azərbaycan bloq kataloqu və arxivi",
                defaultImg != null ? "summary_large_image" : "summary",
                null,
                null,
                null,
                List.of(),
                hasQuery
        );
    }

    public PageMeta forPost(HttpServletRequest request, Post post, ArchivedBody archivedBody) {
        String origin = resolveBaseOrigin(request);
        String canonicalUrl = origin + "/posts/" + post.getId();
        String fallbackDesc = post.getDisplayAuthor() + " — " + post.getBlog().getName();
        String rawCandidate = (post.getExcerpt() != null && !post.getExcerpt().isBlank())
                ? post.getExcerpt()
                : post.getRawText();
        String description = cleanDescription(rawCandidate, fallbackDesc, MAX_DESCRIPTION_CHARS);

        String imageUrl = null;
        if (post.getCoverImageUrl() != null && !post.getCoverImageUrl().isBlank()) {
            imageUrl = toAbsoluteUrl(origin, post.getCoverImageUrl());
        }
        if (imageUrl == null && archivedBody != null) {
            imageUrl = VideoEmbed.findFirstInMarkdown(archivedBody.getBodyMarkdown())
                    .map(VideoEmbed::thumbnailUrl)
                    .filter(Objects::nonNull)
                    .orElse(null);
        }
        if (imageUrl == null) {
            imageUrl = toAbsoluteUrl(origin, placeholderBannerService.bannerForPost(post.getId()));
        }

        String publishedIso = post.getEffectivePublishedAt() != null
                ? post.getEffectivePublishedAt().toInstant().toString()
                : null;
        List<String> tags = post.getCanonicalTopics().stream()
                .limit(6)
                .map(Topic::getNameAz)
                .toList();
        String sectionName = tags.isEmpty() ? null : tags.get(0);
        boolean noindex = post.getCurationStatus() != CurationStatus.PUBLISHED
                && post.getCurationStatus() != CurationStatus.FEATURED;

        return new PageMeta(
                post.getTitle() + " — azblog arxiv",
                description,
                canonicalUrl,
                "article",
                imageUrl,
                post.getTitle(),
                imageUrl != null ? "summary_large_image" : "summary",
                publishedIso,
                post.getDisplayAuthor(),
                sectionName,
                tags,
                noindex
        );
    }

    public PageMeta forAuthorsDirectory(HttpServletRequest request) {
        String origin = resolveBaseOrigin(request);
        String defaultImg = defaultImageUrl(origin);
        return new PageMeta(
                "Müəlliflər və Mənbələr — azblog",
                "azblog kataloqunda dərc edilən müstəqil Azərbaycan bloqları və müəlliflərin tam siyahısı.",
                origin + "/authors",
                "website",
                defaultImg,
                "azblog — Müəlliflər və Mənbələr",
                defaultImg != null ? "summary_large_image" : "summary",
                null,
                null,
                null,
                List.of(),
                false
        );
    }

    public PageMeta forAuthorProfile(HttpServletRequest request, PostService.AuthorProfileView profile) {
        String origin = resolveBaseOrigin(request);
        String fallback = profile.displayName() + " — azblog kataloqunda " + profile.totalPostCount() + " yazı.";
        String description = cleanDescription(profile.bio(), fallback, MAX_DESCRIPTION_CHARS);

        boolean hasAvatar = profile.avatarUrl() != null && !profile.avatarUrl().isBlank();
        String imageUrl = hasAvatar
                ? toAbsoluteUrl(origin, profile.avatarUrl())
                : defaultImageUrl(origin);
        String twitterCard = hasAvatar ? "summary" : (imageUrl != null ? "summary_large_image" : "summary");

        return new PageMeta(
                profile.displayName() + " — azblog müəllif profili",
                description,
                origin + "/authors/" + profile.slug(),
                "profile",
                imageUrl,
                profile.displayName(),
                twitterCard,
                null,
                profile.displayName(),
                null,
                List.of(),
                false
        );
    }

    public PageMeta forSaved(HttpServletRequest request) {
        String origin = resolveBaseOrigin(request);
        String defaultImg = defaultImageUrl(origin);
        return new PageMeta(
                "Sonra oxu — azblog",
                "Brauzerinizdə yadda saxladığınız yazılar siyahısı.",
                origin + "/saved",
                "website",
                defaultImg,
                "Sonra oxu — azblog",
                "summary",
                null,
                null,
                null,
                List.of(),
                true
        );
    }

    private String defaultImageUrl(String origin) {
        String banner = placeholderBannerService.bannerForPost(1L);
        return toAbsoluteUrl(origin, banner);
    }

    private boolean appendQueryParam(StringBuilder sb, boolean hasQueryParam, String name, String value) {
        sb.append(hasQueryParam ? '&' : '?')
                .append(UriUtils.encodeQueryParam(name, StandardCharsets.UTF_8))
                .append('=')
                .append(UriUtils.encodeQueryParam(value, StandardCharsets.UTF_8));
        return true;
    }

    private String collapseWhitespace(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replaceAll("\\s+", " ").trim();
    }
}

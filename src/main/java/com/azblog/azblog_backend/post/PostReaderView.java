package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.link.PostLinkRepository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Immutable projection for the local reader route and OpenGraph/meta generation.
 */
public record PostReaderView(
        Long id,
        BlogRef blog,
        String title,
        String canonicalUrl,
        String waybackUrl,
        String displayAuthor,
        String authorSlug,
        boolean distinctAuthor,
        String coverImageUrl,
        OffsetDateTime effectivePublishedAt,
        String excerpt,
        String descriptionSnippet,
        String curatorNote,
        Integer wordCount,
        List<String> tagList,
        CurationStatus curationStatus,
        boolean flaggedForReview,
        String reviewReason,
        HostingMode effectiveHostingMode,
        List<TopicRef> canonicalTopics,
        String bodyMarkdown,
        String waybackTimestamp,
        String renderedHtml,
        List<PostLinkRepository.Backlink> backlinks,
        boolean manualTopics
) {

    public boolean hasDistinctAuthor() {
        return distinctAuthor;
    }

    public boolean hasCanonicalTopic(String slug) {
        if (slug == null || canonicalTopics == null) {
            return false;
        }
        for (TopicRef topic : canonicalTopics) {
            if (slug.equals(topic.slug())) {
                return true;
            }
        }
        return false;
    }
}

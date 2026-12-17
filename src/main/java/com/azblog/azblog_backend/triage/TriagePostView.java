package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.post.BlogRef;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.TopicRef;
import com.azblog.azblog_backend.blog.HostingMode;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Immutable projection for admin triage queue items, excluding {@code posts.raw_text}.
 */
public record TriagePostView(
        Long id,
        BlogRef blog,
        String title,
        String canonicalUrl,
        String waybackUrl,
        String displayAuthor,
        boolean distinctAuthor,
        OffsetDateTime effectivePublishedAt,
        String excerpt,
        String curatorNote,
        Integer wordCount,
        CurationStatus curationStatus,
        boolean flaggedForReview,
        String reviewReason,
        HostingMode effectiveHostingMode,
        List<TopicRef> canonicalTopics,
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

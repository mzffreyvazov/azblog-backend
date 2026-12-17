package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.HostingMode;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Immutable projection for feed cards, author profile cards, and saved bookmark API responses.
 * Excludes {@code raw_text} so listing pages never pull full article bodies from Postgres.
 */
public record PostCardView(
        Long id,
        BlogRef blog,
        String title,
        String canonicalUrl,
        String waybackUrl,
        String displayAuthor,
        String coverImageUrl,
        OffsetDateTime effectivePublishedAt,
        String excerpt,
        CurationStatus curationStatus,
        HostingMode effectiveHostingMode,
        List<TopicRef> canonicalTopics
) {
}

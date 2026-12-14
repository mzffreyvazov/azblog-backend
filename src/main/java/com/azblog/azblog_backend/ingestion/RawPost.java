package com.azblog.azblog_backend.ingestion;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Normalized ingestion output produced by any {@link IngestionStrategy} before persistence.
 */
public record RawPost(
        String title,
        String canonicalUrl,
        String waybackUrl,
        String waybackTimestamp,
        String author,
        String coverImageUrl,
        OffsetDateTime publishedAt,
        String excerpt,
        String rawText,
        String bodyMarkdown,
        int wordCount,
        List<String> tags
) {
}

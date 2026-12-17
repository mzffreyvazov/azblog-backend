package com.azblog.azblog_backend.post;

/**
 * Lightweight immutable canonical topic projection for post cards, readers, and triage items.
 */
public record TopicRef(
        Long id,
        String slug,
        String nameAz
) {
}

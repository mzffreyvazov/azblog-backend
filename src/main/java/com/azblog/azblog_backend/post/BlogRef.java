package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.HostingMode;

/**
 * Lightweight immutable blog metadata projection for feed, reader, and triage views.
 */
public record BlogRef(
        Long id,
        String slug,
        String name,
        String baseUrl,
        HostingMode hostingMode,
        ActivityStatus activityStatus
) {
}

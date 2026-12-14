package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.HostingMode;

public record FeedFilter(
        HostingMode mode,
        String sourceSlug,
        String topicSlug,
        String authorFilter,
        String query
) {
}

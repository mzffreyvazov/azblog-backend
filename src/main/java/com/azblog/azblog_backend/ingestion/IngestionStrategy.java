package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.IngestMethod;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Strategy contract for fetching and extracting posts from a configured {@link Blog} source.
 */
public interface IngestionStrategy {

    boolean supports(IngestMethod method);

    List<RawPost> fetch(Blog blog, Set<String> existingCanonicalUrls);

    /**
     * Streams fetched posts to {@code onPost} as they are extracted so long archive runs persist incrementally.
     * {@code maxPosts <= 0} means no limit (fetch all available).
     */
    default int fetchAndConsume(Blog blog,
                                Set<String> existingCanonicalUrls,
                                int maxPosts,
                                Consumer<RawPost> onPost) {
        List<RawPost> posts = fetch(blog, existingCanonicalUrls);
        int processed = 0;
        for (RawPost post : posts) {
            if (maxPosts > 0 && processed >= maxPosts) {
                break;
            }
            onPost.accept(post);
            processed++;
        }
        return processed;
    }
}

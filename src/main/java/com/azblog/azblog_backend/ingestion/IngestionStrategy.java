package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.IngestMethod;

import java.util.List;
import java.util.Set;

/**
 * Strategy contract for fetching and extracting posts from a configured {@link Blog} source.
 */
public interface IngestionStrategy {

    boolean supports(IngestMethod method);

    List<RawPost> fetch(Blog blog, Set<String> existingCanonicalUrls);
}

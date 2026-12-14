package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.blog.SlugGenerator;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Coordinates strategy-based ingestion, canonical URL deduplication, and persistence.
 */
@Service
public class IngestionOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(IngestionOrchestrator.class);

    private final BlogRepository blogRepository;
    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final List<IngestionStrategy> strategies;

    public IngestionOrchestrator(BlogRepository blogRepository,
                                 PostRepository postRepository,
                                 ArchivedBodyRepository archivedBodyRepository,
                                 List<IngestionStrategy> strategies) {
        this.blogRepository = blogRepository;
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.strategies = strategies;
    }

    public synchronized List<IngestionResult> ingestAll() {
        List<Blog> blogs = blogRepository.findAllByOrderByNameAsc();
        List<IngestionResult> results = new ArrayList<>(blogs.size());
        for (Blog blog : blogs) {
            results.add(ingestBlogInternal(blog));
        }
        return results;
    }

    public synchronized IngestionResult ingestBlog(Long blogId) {
        Blog blog = blogRepository.findById(blogId)
                .orElseThrow(() -> new IllegalArgumentException("Blog not found: " + blogId));
        return ingestBlogInternal(blog);
    }

    private IngestionResult ingestBlogInternal(Blog blog) {
        IngestionStrategy strategy = strategies.stream()
                .filter(s -> s.supports(blog.getIngestMethod()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No IngestionStrategy found for " + blog.getIngestMethod()));

        try {
            Set<String> existingUrls = postRepository.findCanonicalUrlsByBlogId(blog.getId());
            List<RawPost> fetched = strategy.fetch(blog, existingUrls);

            int saved = 0;
            int skipped = 0;
            for (RawPost raw : fetched) {
                if (postRepository.existsByCanonicalUrl(raw.canonicalUrl())) {
                    skipped++;
                    continue;
                }
                persistNewPost(blog, raw);
                saved++;
            }

            blog.setLastCrawledAt(OffsetDateTime.now());
            blogRepository.save(blog);

            log.info("Ingested blog '{}': fetched={}, saved={}, skippedDuplicates={}",
                    blog.getName(), fetched.size(), saved, skipped);
            return new IngestionResult(blog.getId(), blog.getName(), fetched.size(), saved, skipped, null);
        } catch (Exception e) {
            log.error("Ingestion failed for blog '{}': {}", blog.getName(), e.getMessage(), e);
            return new IngestionResult(blog.getId(), blog.getName(), 0, 0, 0, e.getMessage());
        }
    }

    private void persistNewPost(Blog blog, RawPost raw) {
        Post post = new Post();
        post.setBlog(blog);
        post.setTitle(raw.title());
        post.setSlug(generateUniqueSlug(raw.title()));
        post.setCanonicalUrl(raw.canonicalUrl());
        post.setWaybackUrl(raw.waybackUrl());
        post.setAuthor(raw.author());
        post.setCoverImageUrl(raw.coverImageUrl());
        post.setPublishedAt(raw.publishedAt());
        post.setExcerpt(raw.excerpt());
        post.setRawText(raw.rawText());
        post.setWordCount(raw.wordCount());
        post.setTags(raw.tags() != null && !raw.tags().isEmpty() ? raw.tags().toArray(String[]::new) : null);
        post.setCurationStatus(CurationStatus.PENDING);

        Post savedPost = postRepository.save(post);

        if (blog.getHostingMode() == HostingMode.ARCHIVED_MIRROR
                && raw.bodyMarkdown() != null
                && !raw.bodyMarkdown().isBlank()) {
            ArchivedBody body = new ArchivedBody();
            body.setPost(savedPost);
            body.setBodyMarkdown(raw.bodyMarkdown());
            body.setWaybackTimestamp(raw.waybackTimestamp());
            archivedBodyRepository.save(body);
        }
    }

    private String generateUniqueSlug(String title) {
        String base = SlugGenerator.toSlug(title);
        String candidate = base;
        int counter = 2;
        while (postRepository.existsBySlug(candidate)) {
            candidate = base + "-" + counter;
            counter++;
        }
        return candidate;
    }
}

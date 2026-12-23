package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorResolutionService;
import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.blog.SlugGenerator;
import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.media.MediaPreservationService;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import com.azblog.azblog_backend.web.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Coordinates strategy-based ingestion, canonical URL deduplication, per-source triage policy,
 * noteworthy candidate tagging, and incremental persistence.
 */
@Service
public class IngestionOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(IngestionOrchestrator.class);

    private final BlogRepository blogRepository;
    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final List<IngestionStrategy> strategies;
    private final IngestionProperties properties;
    private final NoteworthyEvaluator noteworthyEvaluator;
    private final ContentExtractor contentExtractor;
    private final MediaPreservationService mediaPreservationService;
    private final WaybackCdxIngestionStrategy waybackStrategy;
    private final AuthorResolutionService authorResolutionService;
    private final TopicService topicService;
    private final TransactionTemplate transactionTemplate;

    public IngestionOrchestrator(BlogRepository blogRepository,
                                 PostRepository postRepository,
                                 ArchivedBodyRepository archivedBodyRepository,
                                 List<IngestionStrategy> strategies,
                                 IngestionProperties properties,
                                 NoteworthyEvaluator noteworthyEvaluator,
                                 ContentExtractor contentExtractor,
                                 MediaPreservationService mediaPreservationService,
                                 WaybackCdxIngestionStrategy waybackStrategy,
                                 AuthorResolutionService authorResolutionService,
                                 TopicService topicService,
                                 TransactionTemplate transactionTemplate) {
        this.blogRepository = blogRepository;
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.strategies = strategies;
        this.properties = properties;
        this.noteworthyEvaluator = noteworthyEvaluator;
        this.contentExtractor = contentExtractor;
        this.mediaPreservationService = mediaPreservationService;
        this.waybackStrategy = waybackStrategy;
        this.authorResolutionService = authorResolutionService;
        this.topicService = topicService;
        this.transactionTemplate = transactionTemplate;
    }

    @CacheEvict(cacheNames = {
            CacheConfig.DAILY_RANKED_FEED,
            CacheConfig.PUBLIC_TOPIC_SUMMARIES,
            CacheConfig.SITEMAP_XML,
            CacheConfig.RSS_FEED_XML
    }, allEntries = true)
    public synchronized List<IngestionResult> ingestAll() {
        List<Blog> blogs = blogRepository.findAllByOrderByNameAsc();
        List<IngestionResult> results = new ArrayList<>(blogs.size());
        for (Blog blog : blogs) {
            results.add(ingestBlogInternal(blog, properties.getMaxPostsPerRun()));
        }
        return results;
    }

    @CacheEvict(cacheNames = {
            CacheConfig.DAILY_RANKED_FEED,
            CacheConfig.PUBLIC_TOPIC_SUMMARIES,
            CacheConfig.SITEMAP_XML,
            CacheConfig.RSS_FEED_XML
    }, allEntries = true)
    public synchronized List<IngestionResult> ingestActiveBlogs() {
        List<Blog> activeBlogs = blogRepository.findAllByOrderByNameAsc().stream()
                .filter(blog -> blog.getActivityStatus() == ActivityStatus.ACTIVE)
                .toList();
        List<IngestionResult> results = new ArrayList<>(activeBlogs.size());
        for (Blog blog : activeBlogs) {
            results.add(ingestBlogInternal(blog, properties.getMaxPostsPerRun()));
        }
        return results;
    }

    @CacheEvict(cacheNames = {
            CacheConfig.DAILY_RANKED_FEED,
            CacheConfig.PUBLIC_TOPIC_SUMMARIES,
            CacheConfig.SITEMAP_XML,
            CacheConfig.RSS_FEED_XML
    }, allEntries = true)
    public synchronized IngestionResult ingestBlog(Long blogId) {
        return ingestBlog(blogId, properties.getMaxPostsPerRun());
    }

    /**
     * Ingests a single blog with an optional limit override ({@code maxPosts <= 0} fetches all available posts).
     */
    @CacheEvict(cacheNames = {
            CacheConfig.DAILY_RANKED_FEED,
            CacheConfig.PUBLIC_TOPIC_SUMMARIES,
            CacheConfig.SITEMAP_XML,
            CacheConfig.RSS_FEED_XML
    }, allEntries = true)
    public synchronized IngestionResult ingestBlog(Long blogId, int maxPosts) {
        Blog blog = blogRepository.findById(blogId)
                .orElseThrow(() -> new ResourceNotFoundException("Blog not found: " + blogId));
        return ingestBlogInternal(blog, maxPosts);
    }

    /**
     * Re-normalizes author names and re-evaluates noteworthy flags for all existing posts in the database.
     */
    @CacheEvict(cacheNames = {
            CacheConfig.DAILY_RANKED_FEED,
            CacheConfig.PUBLIC_TOPIC_SUMMARIES,
            CacheConfig.SITEMAP_XML,
            CacheConfig.RSS_FEED_XML
    }, allEntries = true)
    public synchronized int refreshExistingMetadata() {
        List<Post> posts = postRepository.findAllWithBlog();
        List<Long> triagePostIds = posts.stream()
                .filter(p -> p.getBlog() != null && p.getBlog().isRequiresTriage())
                .map(Post::getId)
                .toList();
        Map<Long, String> markdownByPostId = new HashMap<>(triagePostIds.size() * 2);
        for (int start = 0; start < triagePostIds.size(); start += 500) {
            List<Long> chunk = triagePostIds.subList(start, Math.min(start + 500, triagePostIds.size()));
            for (ArchivedBody body : archivedBodyRepository.findAllById(chunk)) {
                markdownByPostId.put(body.getPostId(), body.getBodyMarkdown());
            }
        }

        List<Post> changedPosts = new ArrayList<>();
        for (Post post : posts) {
            boolean changed = false;
            Author resolvedAuthor = authorResolutionService.resolveForPost(
                    post.getAuthor(), post.getBlog());
            Long resolvedAuthorId = resolvedAuthor != null ? resolvedAuthor.getId() : null;
            Long currentAuthorId = post.getAuthorEntity() != null ? post.getAuthorEntity().getId() : null;
            if (!java.util.Objects.equals(resolvedAuthorId, currentAuthorId)) {
                post.setAuthorEntity(resolvedAuthor);
                changed = true;
            }
            if (resolvedAuthor != null) {
                if (!resolvedAuthor.getDisplayName().equals(post.getAuthor())) {
                    post.setAuthor(resolvedAuthor.getDisplayName());
                    changed = true;
                }
            } else if (post.getAuthor() != null && !post.getAuthor().isBlank()
                    && contentExtractor.isGenericAuthor(post.getAuthor())) {
                post.setAuthor(null);
                changed = true;
            }
            if (post.getBlog().isRequiresTriage()) {
                String markdown = markdownByPostId.get(post.getId());
                int wordCount = post.getWordCount() != null ? post.getWordCount() : 0;
                NoteworthyEvaluator.Evaluation eval = noteworthyEvaluator.evaluate(
                        post.getTitle(), markdown, post.getRawText(), wordCount, post.getTagList());
                if (post.isFlaggedForReview() != eval.flaggedForReview()
                        || !java.util.Objects.equals(post.getReviewReason(), eval.reason())) {
                    post.setFlaggedForReview(eval.flaggedForReview());
                    post.setReviewReason(eval.reason());
                    changed = true;
                }
                if (post.getCurationStatus() == CurationStatus.PENDING && !eval.flaggedForReview()) {
                    post.setCurationStatus(CurationStatus.PUBLISHED);
                    changed = true;
                }
            }
            if (changed) {
                changedPosts.add(post);
            }
        }
        if (!changedPosts.isEmpty()) {
            postRepository.saveAll(changedPosts);
        }
        topicService.classifyAndSaveBatch(posts, true);
        return changedPosts.size();
    }

    private IngestionResult ingestBlogInternal(Blog blog, int maxPosts) {
        IngestionStrategy strategy = strategies.stream()
                .filter(s -> s.supports(blog.getIngestMethod()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No IngestionStrategy found for " + blog.getIngestMethod()));

        try {
            List<Post> existingPosts = postRepository.findByBlogId(blog.getId());
            boolean allowTruncatedUpgrades = blog.getIngestMethod() == IngestMethod.WAYBACK_CDX && maxPosts <= 0;
            Set<String> urlsToSkip = new HashSet<>();
            Map<String, Post> existingByDedupKey = new HashMap<>();
            Map<String, Post> existingByTitleDateKey = new HashMap<>();
            int upgradeCandidateCount = 0;
            for (Post existing : existingPosts) {
                String dKey = UrlNormalizer.dedupKey(existing.getCanonicalUrl());
                if (!dKey.isEmpty()) {
                    existingByDedupKey.putIfAbsent(dKey, existing);
                }
                String tdKey = UrlNormalizer.titleDateKey(existing.getTitle(), existing.getPublishedAt());
                if (tdKey != null) {
                    existingByTitleDateKey.putIfAbsent(tdKey, existing);
                }
                if (allowTruncatedUpgrades && isUpgradeCandidate(existing)) {
                    upgradeCandidateCount++;
                } else {
                    urlsToSkip.add(existing.getCanonicalUrl());
                }
            }
            if (upgradeCandidateCount > 0) {
                log.info("Wayback full ingest for '{}' will also attempt to upgrade {} short/truncated existing post(s)",
                        blog.getName(), upgradeCandidateCount);
            }

            AtomicInteger fetched = new AtomicInteger();
            AtomicInteger saved = new AtomicInteger();
            AtomicInteger upgraded = new AtomicInteger();
            AtomicInteger skipped = new AtomicInteger();
            AtomicInteger failedPosts = new AtomicInteger();

            Consumer<RawPost> onPost = raw -> {
                try {
                    if (raw == null || !UrlNormalizer.isHttpUrl(raw.canonicalUrl())) {
                        log.warn("Skipping post with invalid or non-HTTP(S) canonicalUrl '{}' from '{}'",
                                raw != null ? raw.canonicalUrl() : null, blog.getName());
                        skipped.incrementAndGet();
                        return;
                    }
                    String dedupKey = UrlNormalizer.dedupKey(raw.canonicalUrl());
                    String titleDateKey = UrlNormalizer.titleDateKey(raw.title(), raw.publishedAt());
                    Post existing = existingByDedupKey.get(dedupKey);
                    if (existing == null && titleDateKey != null) {
                        existing = existingByTitleDateKey.get(titleDateKey);
                    }
                    if (existing != null) {
                        if (allowTruncatedUpgrades && shouldUpgradeExistingPost(existing, raw)) {
                            Post updated = upgradeExistingPost(blog, existing.getId(), raw);
                            if (updated != null) {
                                existingByDedupKey.put(dedupKey, updated);
                                if (titleDateKey != null) {
                                    existingByTitleDateKey.put(titleDateKey, updated);
                                }
                                urlsToSkip.add(updated.getCanonicalUrl());
                                upgraded.incrementAndGet();
                                return;
                            }
                        }
                        skipped.incrementAndGet();
                        return;
                    }
                    if (postRepository.existsByCanonicalUrl(raw.canonicalUrl())) {
                        skipped.incrementAndGet();
                        return;
                    }
                    Post savedPost = persistNewPost(blog, raw);
                    urlsToSkip.add(raw.canonicalUrl());
                    if (savedPost != null) {
                        existingByDedupKey.put(dedupKey, savedPost);
                        if (titleDateKey != null) {
                            existingByTitleDateKey.put(titleDateKey, savedPost);
                        }
                    }
                    saved.incrementAndGet();
                } catch (Exception e) {
                    failedPosts.incrementAndGet();
                    log.warn("Failed persisting post '{}' ({}) from '{}': {}",
                            raw != null ? raw.title() : null,
                            raw != null ? raw.canonicalUrl() : null,
                            blog.getName(),
                            e.getMessage(),
                            e);
                }
            };

            fetched.addAndGet(strategy.fetchAndConsume(blog, urlsToSkip, maxPosts, onPost));

            if (blog.getIngestMethod() != IngestMethod.WAYBACK_CDX
                    && blog.getExtractionConfig() != null
                    && blog.getExtractionConfig().isArchiveBackfill()) {
                int remaining = maxPosts <= 0 ? 0 : Math.max(0, maxPosts - saved.get());
                if (maxPosts <= 0 || remaining > 0) {
                    log.info("Running secondary Wayback backfill for '{}' (remaining limit={})",
                            blog.getName(), maxPosts <= 0 ? "ALL" : remaining);
                    fetched.addAndGet(waybackStrategy.fetchAndConsume(blog, urlsToSkip, remaining, onPost));
                }
            }

            blog.setLastCrawledAt(OffsetDateTime.now());
            blogRepository.save(blog);

            log.info("Ingested blog '{}': fetched={}, saved={}, upgraded={}, skippedDuplicates={}, failedPosts={}",
                    blog.getName(), fetched.get(), saved.get(), upgraded.get(), skipped.get(), failedPosts.get());
            return new IngestionResult(
                    blog.getId(), blog.getName(), fetched.get(), saved.get(), upgraded.get(), skipped.get(), failedPosts.get(), null);
        } catch (Exception e) {
            log.error("Ingestion failed for blog '{}': {}", blog.getName(), e.getMessage(), e);
            return new IngestionResult(blog.getId(), blog.getName(), 0, 0, 0, 0, 0, e.getMessage());
        }
    }

    static boolean isUpgradeCandidate(Post existing) {
        if (existing == null) {
            return false;
        }
        String raw = existing.getRawText();
        if (raw == null || raw.isBlank()) {
            return true;
        }
        String trimmed = raw.trim();
        return trimmed.endsWith("...") || trimmed.endsWith("…") || trimmed.length() < 400;
    }

    static boolean isTruncatedBody(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return true;
        }
        String trimmed = rawText.trim();
        return trimmed.endsWith("...") || trimmed.endsWith("…") || trimmed.length() < 250;
    }

    static boolean shouldUpgradeExistingPost(Post existing, RawPost raw) {
        if (existing == null || raw == null
                || raw.rawText() == null || raw.rawText().isBlank()
                || raw.bodyMarkdown() == null || raw.bodyMarkdown().isBlank()) {
            return false;
        }
        String oldText = existing.getRawText() != null ? existing.getRawText().trim() : "";
        String newText = raw.rawText().trim();
        if (newText.length() <= oldText.length() + 40) {
            return false;
        }
        return isTruncatedBody(oldText) || newText.length() >= (int) (oldText.length() * 1.25);
    }

    private Post upgradeExistingPost(Blog blog, Long postId, RawPost raw) {
        PersistedPost persisted = transactionTemplate.execute(status -> {
            Post post = postRepository.findById(postId).orElse(null);
            if (post == null) {
                return null;
            }
            boolean wasTruncated = isTruncatedBody(post.getRawText());

            post.setRawText(raw.rawText());
            post.setExcerpt(raw.excerpt());
            post.setWordCount(raw.wordCount());

            if (UrlNormalizer.isHttpUrl(raw.waybackUrl())) {
                post.setWaybackUrl(raw.waybackUrl().trim());
            }
            if (raw.publishedAt() != null && (post.getPublishedAt() == null || isMidnightUtc(post.getPublishedAt()))) {
                post.setPublishedAt(raw.publishedAt());
            }
            String coverImage = raw.coverImageUrl();
            if ((post.getCoverImageUrl() == null || post.getCoverImageUrl().isBlank())
                    && (UrlNormalizer.isHttpUrl(coverImage) || UrlNormalizer.isSafeLocalPath(coverImage))) {
                post.setCoverImageUrl(coverImage.trim());
            }
            if (post.getTagList().isEmpty() && raw.tags() != null && !raw.tags().isEmpty()) {
                post.setTags(raw.tags().toArray(String[]::new));
            }
            if (post.getAuthorEntity() == null) {
                Author resolvedAuthor = authorResolutionService.resolveForPost(raw.author(), blog);
                if (resolvedAuthor != null) {
                    post.setAuthorEntity(resolvedAuthor);
                    post.setAuthor(resolvedAuthor.getDisplayName());
                }
            }

            if (blog.isRequiresTriage()) {
                NoteworthyEvaluator.Evaluation eval = noteworthyEvaluator.evaluate(
                        post.getTitle(), raw.bodyMarkdown(), raw.rawText(), raw.wordCount(), post.getTagList());
                post.setFlaggedForReview(eval.flaggedForReview());
                post.setReviewReason(eval.reason());
                if (post.getCurationStatus() == CurationStatus.PENDING) {
                    if (!eval.flaggedForReview()) {
                        post.setCurationStatus(CurationStatus.PUBLISHED);
                    }
                } else if (post.getCurationStatus() == CurationStatus.REJECTED && wasTruncated) {
                    post.setCurationStatus(eval.flaggedForReview() ? CurationStatus.PENDING : CurationStatus.PUBLISHED);
                }
            }

            Post savedPost = postRepository.save(post);
            topicService.classifyAndSave(savedPost, false);

            ArchivedBody body = archivedBodyRepository.findById(savedPost.getId()).orElseGet(() -> {
                ArchivedBody created = new ArchivedBody();
                created.setPost(savedPost);
                return created;
            });
            body.setBodyMarkdown(raw.bodyMarkdown());
            if (raw.waybackTimestamp() != null && !raw.waybackTimestamp().isBlank()) {
                body.setWaybackTimestamp(raw.waybackTimestamp());
            }
            ArchivedBody savedBody = archivedBodyRepository.save(body);
            return new PersistedPost(savedPost, savedBody, true);
        });

        if (persisted != null && persisted.shouldMirror()) {
            try {
                mediaPreservationService.preserveMediaForPost(persisted.post(), persisted.archivedBody(), true);
            } catch (Exception e) {
                log.warn("Media preservation failed after upgrading post '{}' ({}): {}",
                        persisted.post().getTitle(), persisted.post().getId(), e.getMessage());
            }
            return persisted.post();
        }
        return null;
    }

    private boolean isMidnightUtc(OffsetDateTime dt) {
        return dt != null
                && dt.getHour() == 0
                && dt.getMinute() == 0
                && dt.getSecond() == 0
                && dt.getOffset().equals(java.time.ZoneOffset.UTC);
    }

    private Post persistNewPost(Blog blog, RawPost raw) {
        PersistedPost persisted = transactionTemplate.execute(status -> {
            Post post = new Post();
            post.setBlog(blog);
            post.setTitle(raw.title());
            post.setSlug(generateUniqueSlug(raw.title()));
            post.setCanonicalUrl(raw.canonicalUrl());
            post.setWaybackUrl(UrlNormalizer.isHttpUrl(raw.waybackUrl()) ? raw.waybackUrl().trim() : null);
            Author resolvedAuthor = authorResolutionService.resolveForPost(raw.author(), blog);
            post.setAuthorEntity(resolvedAuthor);
            if (resolvedAuthor != null) {
                post.setAuthor(resolvedAuthor.getDisplayName());
            } else if (raw.author() != null && !contentExtractor.isGenericAuthor(raw.author())) {
                post.setAuthor(raw.author());
            } else {
                post.setAuthor(null);
            }
            String coverImage = raw.coverImageUrl();
            post.setCoverImageUrl((UrlNormalizer.isHttpUrl(coverImage) || UrlNormalizer.isSafeLocalPath(coverImage))
                    ? coverImage.trim()
                    : null);
            post.setPublishedAt(raw.publishedAt());
            post.setExcerpt(raw.excerpt());
            post.setRawText(raw.rawText());
            post.setWordCount(raw.wordCount());
            post.setTags(raw.tags() != null && !raw.tags().isEmpty() ? raw.tags().toArray(String[]::new) : null);

            if (!blog.isRequiresTriage()) {
                post.setCurationStatus(CurationStatus.PUBLISHED);
                post.setFlaggedForReview(false);
                post.setReviewReason(null);
            } else {
                NoteworthyEvaluator.Evaluation eval = noteworthyEvaluator.evaluate(
                        raw.title(), raw.bodyMarkdown(), raw.rawText(), raw.wordCount(), raw.tags());
                post.setFlaggedForReview(eval.flaggedForReview());
                post.setReviewReason(eval.reason());
                // Auto-publish if NOT deemed unworthy; hold flagged posts in PENDING triage
                post.setCurationStatus(eval.flaggedForReview() ? CurationStatus.PENDING : CurationStatus.PUBLISHED);
            }

            Post savedPost = postRepository.save(post);
            topicService.classifyAndSave(savedPost, false);

            ArchivedBody savedBody = null;
            boolean shouldMirror = raw.waybackUrl() != null || blog.shouldMirrorLocally(raw.publishedAt());
            if (shouldMirror
                    && raw.bodyMarkdown() != null
                    && !raw.bodyMarkdown().isBlank()) {
                ArchivedBody body = new ArchivedBody();
                body.setPost(savedPost);
                body.setBodyMarkdown(raw.bodyMarkdown());
                body.setWaybackTimestamp(raw.waybackTimestamp());
                savedBody = archivedBodyRepository.save(body);
            }

            return new PersistedPost(savedPost, savedBody, shouldMirror);
        });

        // Media preservation performs outbound HTTP downloads and stays strictly outside the DB transaction.
        if (persisted != null && persisted.shouldMirror()) {
            try {
                mediaPreservationService.preserveMediaForPost(persisted.post(), persisted.archivedBody());
            } catch (Exception e) {
                log.warn("Media preservation failed for post '{}' ({}): {}",
                        persisted.post().getTitle(), persisted.post().getId(), e.getMessage());
            }
        }
        return persisted != null ? persisted.post() : null;
    }

    private record PersistedPost(Post post, ArchivedBody archivedBody, boolean shouldMirror) {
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

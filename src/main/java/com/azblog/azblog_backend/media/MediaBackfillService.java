package com.azblog.azblog_backend.media;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.ingestion.NoteworthyEvaluator;
import com.azblog.azblog_backend.ingestion.WaybackCdxIngestionStrategy;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.web.ResourceNotFoundException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Backfills media assets for existing mirrored posts (including re-extracting Wayback HTML snapshots
 * that were originally ingested with {@code stripImages = true}) using bounded worker concurrency.
 */
@Service
public class MediaBackfillService {

    private static final Logger log = LoggerFactory.getLogger(MediaBackfillService.class);
    private static final Pattern EXTERNAL_MARKDOWN_IMAGE = Pattern.compile("!\\[[^\\]]*\\]\\(https?://");

    private final BlogRepository blogRepository;
    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final MediaAssetRepository mediaAssetRepository;
    private final MediaPreservationService mediaPreservationService;
    private final MediaProperties mediaProperties;
    private final IngestionHttpClient httpClient;
    private final IngestionProperties ingestionProperties;
    private final ContentExtractor contentExtractor;
    private final WaybackCdxIngestionStrategy waybackStrategy;
    private final NoteworthyEvaluator noteworthyEvaluator;
    private final TransactionTemplate transactionTemplate;

    public MediaBackfillService(BlogRepository blogRepository,
                                PostRepository postRepository,
                                ArchivedBodyRepository archivedBodyRepository,
                                MediaAssetRepository mediaAssetRepository,
                                MediaPreservationService mediaPreservationService,
                                MediaProperties mediaProperties,
                                IngestionHttpClient httpClient,
                                IngestionProperties ingestionProperties,
                                ContentExtractor contentExtractor,
                                WaybackCdxIngestionStrategy waybackStrategy,
                                NoteworthyEvaluator noteworthyEvaluator,
                                TransactionTemplate transactionTemplate) {
        this.blogRepository = blogRepository;
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaPreservationService = mediaPreservationService;
        this.mediaProperties = mediaProperties;
        this.httpClient = httpClient;
        this.ingestionProperties = ingestionProperties;
        this.contentExtractor = contentExtractor;
        this.waybackStrategy = waybackStrategy;
        this.noteworthyEvaluator = noteworthyEvaluator;
        this.transactionTemplate = transactionTemplate;
    }

    public List<BackfillSummary> backfillAll(boolean reExtractWayback) {
        return backfillAll(reExtractWayback, true);
    }

    public List<BackfillSummary> backfillAll(boolean reExtractWayback, boolean publishedOnly) {
        return backfillAll(reExtractWayback, publishedOnly, false, false);
    }

    public List<BackfillSummary> backfillAll(boolean reExtractWayback,
                                             boolean publishedOnly,
                                             boolean forceReExtract,
                                             boolean retryFailed) {
        List<Blog> blogs = blogRepository.findAllByOrderByNameAsc();
        List<BackfillSummary> summaries = new ArrayList<>(blogs.size());
        for (Blog blog : blogs) {
            if (blog.getActivityStatus() == ActivityStatus.ACTIVE
                    && blog.getHostingMode() == HostingMode.EXTERNAL_LINK) {
                continue;
            }
            summaries.add(backfillBlog(blog.getId(), reExtractWayback, publishedOnly, 0, forceReExtract, retryFailed));
        }
        return summaries;
    }

    public BackfillSummary backfillBlog(Long blogId, boolean reExtractWayback) {
        return backfillBlog(blogId, reExtractWayback, true, 0);
    }

    public BackfillSummary backfillBlog(Long blogId, boolean reExtractWayback, boolean publishedOnly, int limit) {
        return backfillBlog(blogId, reExtractWayback, publishedOnly, limit, false, false);
    }

    public BackfillSummary backfillBlog(Long blogId,
                                      boolean reExtractWayback,
                                      boolean publishedOnly,
                                      int limit,
                                      boolean forceReExtract,
                                      boolean retryFailed) {
        Blog blog = blogRepository.findById(blogId)
                .orElseThrow(() -> new ResourceNotFoundException("Blog not found: " + blogId));

        List<Post> posts = postRepository.findByBlogId(blogId);
        Map<Long, ArchivedBody> bodiesByPostId = loadBodiesByPostId(posts);
        Set<Long> postsWithMedia = mediaAssetRepository.findPostIdsWithMediaByBlogId(blogId);
        Set<Long> postsWithFailedMedia = retryFailed
                ? mediaAssetRepository.findPostIdsWithFailedMediaByBlogId(blogId)
                : Set.of();

        List<BackfillCandidate> eligible = new ArrayList<>();
        for (Post post : posts) {
            if (publishedOnly
                    && post.getCurationStatus() != CurationStatus.PUBLISHED
                    && post.getCurationStatus() != CurationStatus.FEATURED) {
                continue;
            }
            ArchivedBody archivedBody = bodiesByPostId.get(post.getId());
            boolean isMirroredPost = blog.getHostingMode() == HostingMode.ARCHIVED_MIRROR
                    || post.getWaybackUrl() != null
                    || blog.shouldMirrorLocally(post.getPublishedAt())
                    || archivedBody != null;
            if (!isMirroredPost) {
                continue;
            }

            boolean isArchivedCandidate = (blog.getHostingMode() == HostingMode.ARCHIVED_MIRROR || post.getWaybackUrl() != null)
                    && archivedBody != null
                    && archivedBody.getWaybackTimestamp() != null
                    && !archivedBody.getWaybackTimestamp().isBlank();
            boolean isLiveCandidate = !isArchivedCandidate
                    && blog.getActivityStatus() != ActivityStatus.ARCHIVED_ONLY
                    && post.getCanonicalUrl() != null
                    && !post.getCanonicalUrl().isBlank()
                    && (archivedBody != null || blog.shouldMirrorLocally(post.getPublishedAt()));
            ReExtractMode reExtractMode = ReExtractMode.NONE;
            if (forceReExtract) {
                if (isArchivedCandidate) {
                    reExtractMode = ReExtractMode.WAYBACK;
                } else if (isLiveCandidate) {
                    reExtractMode = ReExtractMode.LIVE;
                }
            } else if (reExtractWayback && isArchivedCandidate && !postsWithMedia.contains(post.getId())) {
                reExtractMode = ReExtractMode.WAYBACK;
            }
            boolean needsMedia = needsMediaPreservation(post, archivedBody)
                    || (retryFailed && postsWithFailedMedia.contains(post.getId()));

            if (reExtractMode != ReExtractMode.NONE || needsMedia) {
                eligible.add(new BackfillCandidate(post, archivedBody, reExtractMode));
            }
        }

        if (limit > 0 && eligible.size() > limit) {
            eligible = eligible.subList(0, limit);
        }

        if (eligible.isEmpty()) {
            log.info("Media backfill skipped for '{}': 0 eligible posts (publishedOnly={})", blog.getName(), publishedOnly);
            return new BackfillSummary(blog.getId(), blog.getName(), 0, 0, 0);
        }

        boolean isArchivedBlog = blog.getActivityStatus() == ActivityStatus.ARCHIVED_ONLY
                || blog.getHostingMode() == HostingMode.ARCHIVED_MIRROR;
        int maxConcurrency = Math.min(6,
                isArchivedBlog ? mediaProperties.getWaybackConcurrency() : mediaProperties.getLiveConcurrency());
        int poolSize = Math.max(1, Math.min(eligible.size(), maxConcurrency));

        AtomicInteger processedPosts = new AtomicInteger();
        AtomicInteger storedImages = new AtomicInteger();
        AtomicInteger failedImages = new AtomicInteger();
        AtomicInteger waybackFetches = new AtomicInteger();
        AtomicInteger liveFetches = new AtomicInteger();
        int totalEligible = eligible.size();

        log.info("Starting media backfill for '{}': {} eligible posts (poolSize={}, publishedOnly={}, forceReExtract={}, retryFailed={})",
                blog.getName(), totalEligible, poolSize, publishedOnly, forceReExtract, retryFailed);

        try (ExecutorService pool = Executors.newFixedThreadPool(poolSize)) {
            List<Future<?>> futures = new ArrayList<>(totalEligible);
            for (BackfillCandidate candidate : eligible) {
                futures.add(pool.submit(() -> {
                    Post post = candidate.post();
                    ArchivedBody archivedBody = candidate.archivedBody();
                    if (candidate.reExtractMode() == ReExtractMode.WAYBACK) {
                        int fetchIdx = waybackFetches.getAndIncrement();
                        long delay = Math.min(500L, ingestionProperties.getWaybackDelayMs());
                        if (fetchIdx >= poolSize && delay > 0) {
                            try {
                                Thread.sleep(delay);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                        reExtractArchivedSnapshot(blog, post, archivedBody, forceReExtract);
                    } else if (candidate.reExtractMode() == ReExtractMode.LIVE) {
                        int fetchIdx = liveFetches.getAndIncrement();
                        if (fetchIdx >= poolSize) {
                            try {
                                Thread.sleep(120L);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                        LiveReExtractResult liveResult = reExtractLiveArticle(blog, post, archivedBody);
                        archivedBody = liveResult.archivedBody();
                    }

                    if (needsMediaPreservation(post, archivedBody)
                            || (retryFailed && postsWithFailedMedia.contains(post.getId()))) {
                        MediaPreservationService.PreservationResult result =
                                mediaPreservationService.preserveMediaForPost(post, archivedBody, retryFailed);
                        storedImages.addAndGet(result.storedCount());
                        failedImages.addAndGet(result.failedCount());
                    }

                    int done = processedPosts.incrementAndGet();
                    if (done % 10 == 0 || done == totalEligible) {
                        log.info("Media backfill progress for '{}': {}/{} posts processed, stored={}, failed={}",
                                blog.getName(), done, totalEligible, storedImages.get(), failedImages.get());
                    }
                }));
            }

            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    log.warn("Worker failed during media backfill for '{}': {}", blog.getName(), e.getMessage());
                }
            }
        }

        log.info("Media backfill completed for '{}': postsProcessed={}, stored={}, failed={}",
                blog.getName(), processedPosts.get(), storedImages.get(), failedImages.get());
        return new BackfillSummary(blog.getId(), blog.getName(), processedPosts.get(), storedImages.get(), failedImages.get());
    }

    /**
     * Targeted re-extraction pass for an already-ingested blog to recover embedded videos
     * (YouTube, Vimeo, Dailymotion — both modern iframes and legacy Flash objects) from live
     * post pages or stored Wayback snapshots. Only updates posts where at least one video embed
     * is discovered, and preserves any local image rewrites afterwards.
     */
    public VideoBackfillSummary backfillVideoEmbedsForBlog(Long blogId, int limit) {
        Blog blog = blogRepository.findById(blogId)
                .orElseThrow(() -> new ResourceNotFoundException("Blog not found: " + blogId));

        List<Post> posts = postRepository.findByBlogId(blogId);
        Map<Long, ArchivedBody> bodiesByPostId = loadBodiesByPostId(posts);
        List<BackfillCandidate> candidates = new ArrayList<>();
        for (Post post : posts) {
            ArchivedBody archivedBody = bodiesByPostId.get(post.getId());
            if (archivedBody == null) {
                continue;
            }
            candidates.add(new BackfillCandidate(post, archivedBody, ReExtractMode.LIVE));
        }

        if (limit > 0 && candidates.size() > limit) {
            candidates = candidates.subList(0, limit);
        }
        if (candidates.isEmpty()) {
            return new VideoBackfillSummary(blog.getId(), blog.getName(), 0, 0, 0);
        }

        boolean isWaybackBlog = blog.getActivityStatus() == ActivityStatus.ARCHIVED_ONLY
                || blog.getHostingMode() == HostingMode.ARCHIVED_MIRROR;
        int maxConcurrency = Math.min(6,
                isWaybackBlog ? mediaProperties.getWaybackConcurrency() : mediaProperties.getLiveConcurrency());
        int poolSize = Math.max(1, Math.min(candidates.size(), maxConcurrency));

        AtomicInteger scanned = new AtomicInteger();
        AtomicInteger updatedPosts = new AtomicInteger();
        AtomicInteger totalVideos = new AtomicInteger();
        AtomicInteger waybackFetches = new AtomicInteger();

        log.info("Starting video embed backfill for '{}': {} mirrored posts (poolSize={})",
                blog.getName(), candidates.size(), poolSize);

        try (ExecutorService pool = Executors.newFixedThreadPool(poolSize)) {
            List<Future<?>> futures = new ArrayList<>(candidates.size());
            for (BackfillCandidate candidate : candidates) {
                futures.add(pool.submit(() -> {
                    Post post = candidate.post();
                    ArchivedBody archivedBody = candidate.archivedBody();
                    boolean useWayback = archivedBody.getWaybackTimestamp() != null
                            && !archivedBody.getWaybackTimestamp().isBlank();
                    String fetchUrl = useWayback
                            ? "https://web.archive.org/web/" + archivedBody.getWaybackTimestamp().trim()
                              + "id_/" + post.getCanonicalUrl()
                            : post.getCanonicalUrl();
                    try {
                        if (useWayback) {
                            int idx = waybackFetches.getAndIncrement();
                            long delay = Math.min(500L, ingestionProperties.getWaybackDelayMs());
                            if (idx >= poolSize && delay > 0) {
                                Thread.sleep(delay);
                            }
                        }
                        String html = httpClient.fetchUtf8(fetchUrl);
                        ContentExtractor.ExtractedContent extracted = contentExtractor.extractFromHtml(
                                post.getCanonicalUrl(), html, blog.getExtractionConfig(), false);
                        int embedCount = VideoEmbed.countInMarkdown(extracted.markdown())
                                + AudioEmbed.countInMarkdown(extracted.markdown());
                        if (embedCount > 0) {
                            archivedBody.setBodyMarkdown(extracted.markdown());
                            archivedBodyRepository.save(archivedBody);

                            // Re-apply local /media/ image rewrites so preserved images stay local
                            mediaPreservationService.preserveMediaForPost(post, archivedBody, false);

                            boolean postChanged = false;
                            int existingWords = post.getWordCount() != null ? post.getWordCount() : 0;
                            if (extracted.wordCount() >= existingWords || existingWords == 0) {
                                post.setRawText(extracted.plainText());
                                post.setExcerpt(extracted.excerpt());
                                post.setWordCount(extracted.wordCount());
                                postChanged = true;
                            }
                            if (post.getCurationStatus() == CurationStatus.PENDING) {
                                NoteworthyEvaluator.Evaluation eval = noteworthyEvaluator.evaluate(
                                        post.getTitle(),
                                        archivedBody.getBodyMarkdown(),
                                        post.getRawText(),
                                        post.getWordCount() != null ? post.getWordCount() : 0,
                                        post.getTagList()
                                );
                                post.setFlaggedForReview(eval.flaggedForReview());
                                post.setReviewReason(eval.reason());
                                postChanged = true;
                            }
                            if (postChanged) {
                                postRepository.save(post);
                            }
                            updatedPosts.incrementAndGet();
                            totalVideos.addAndGet(embedCount);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        log.warn("Video backfill fetch failed for post {} ({}): {}",
                                post.getId(), fetchUrl, e.getMessage());
                    } finally {
                        scanned.incrementAndGet();
                    }
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    log.warn("Video backfill worker failed for '{}': {}", blog.getName(), e.getMessage());
                }
            }
        }

        log.info("Video embed backfill completed for '{}': scanned={}, updatedPosts={}, videosFound={}",
                blog.getName(), scanned.get(), updatedPosts.get(), totalVideos.get());
        return new VideoBackfillSummary(blog.getId(), blog.getName(), scanned.get(), updatedPosts.get(), totalVideos.get());
    }

    public PostRepairSummary repairPostMedia(Long postId) {
        Post post = postRepository.findByIdWithBlog(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post not found: " + postId));
        ArchivedBody archivedBody = archivedBodyRepository.findById(postId).orElse(null);

        boolean reExtracted = false;
        if (archivedBody != null
                && archivedBody.getWaybackTimestamp() != null
                && !archivedBody.getWaybackTimestamp().isBlank()) {
            reExtractArchivedSnapshot(post.getBlog(), post, archivedBody, true);
            reExtracted = true;
        } else if ((archivedBody != null || post.getBlog().shouldMirrorLocally(post.getPublishedAt()))
                && post.getBlog().getActivityStatus() != ActivityStatus.ARCHIVED_ONLY
                && post.getCanonicalUrl() != null
                && !post.getCanonicalUrl().isBlank()) {
            LiveReExtractResult liveResult = reExtractLiveArticle(post.getBlog(), post, archivedBody);
            archivedBody = liveResult.archivedBody();
            reExtracted = liveResult.updated();
        }

        MediaPreservationService.PreservationResult result =
                mediaPreservationService.preserveMediaForPost(post, archivedBody, true);
        int embedsFound = archivedBody != null
                ? VideoEmbed.countInMarkdown(archivedBody.getBodyMarkdown())
                  + AudioEmbed.countInMarkdown(archivedBody.getBodyMarkdown())
                : 0;
        return new PostRepairSummary(
                post.getId(),
                post.getTitle(),
                result.storedCount(),
                result.failedCount(),
                embedsFound,
                reExtracted
        );
    }

    private Map<Long, ArchivedBody> loadBodiesByPostId(List<Post> posts) {
        if (posts == null || posts.isEmpty()) {
            return Map.of();
        }
        List<Long> postIds = posts.stream().map(Post::getId).toList();
        return archivedBodyRepository.findAllById(postIds).stream()
                .collect(Collectors.toMap(ArchivedBody::getPostId, Function.identity()));
    }

    private LiveReExtractResult reExtractLiveArticle(Blog blog, Post post, ArchivedBody archivedBody) {
        try {
            String html = httpClient.fetchUtf8(post.getCanonicalUrl());
            if (html == null || html.isBlank()) {
                return new LiveReExtractResult(archivedBody, false);
            }
            Document doc = Jsoup.parse(html, post.getCanonicalUrl());
            ContentExtractor.ExtractedContent extracted = contentExtractor.extractFromHtml(
                    post.getCanonicalUrl(), html, blog.getExtractionConfig(), false);

            int existingWords = post.getWordCount() != null ? post.getWordCount() : 0;
            boolean hasVisualOrEmbed = extracted.markdown().contains("![")
                    || VideoEmbed.countInMarkdown(extracted.markdown()) > 0
                    || AudioEmbed.countInMarkdown(extracted.markdown()) > 0;
            boolean acceptable = !extracted.markdown().isBlank()
                    && (extracted.wordCount() >= existingWords
                    || (hasVisualOrEmbed && extracted.wordCount() >= existingWords / 2));
            if (!acceptable) {
                return new LiveReExtractResult(archivedBody, false);
            }

            if (archivedBody == null) {
                archivedBody = transactionTemplate.execute(status -> {
                    Post managedPost = postRepository.getReferenceById(post.getId());
                    ArchivedBody created = new ArchivedBody();
                    created.setPost(managedPost);
                    created.setBodyMarkdown(extracted.markdown());
                    return archivedBodyRepository.save(created);
                });
            } else {
                archivedBody.setBodyMarkdown(extracted.markdown());
                archivedBody = archivedBodyRepository.save(archivedBody);
            }

            boolean postChanged = false;
            if (extracted.wordCount() >= existingWords || existingWords == 0) {
                post.setRawText(extracted.plainText());
                post.setExcerpt(extracted.excerpt());
                post.setWordCount(extracted.wordCount());
                postChanged = true;
            }
            if (post.getCurationStatus() == CurationStatus.PENDING) {
                NoteworthyEvaluator.Evaluation eval = noteworthyEvaluator.evaluate(
                        post.getTitle(),
                        archivedBody.getBodyMarkdown(),
                        post.getRawText(),
                        post.getWordCount() != null ? post.getWordCount() : 0,
                        post.getTagList()
                );
                post.setFlaggedForReview(eval.flaggedForReview());
                post.setReviewReason(eval.reason());
                postChanged = true;
            }
            if (post.getCoverImageUrl() == null || post.getCoverImageUrl().isBlank()) {
                String cover = contentExtractor.extractCoverImage(doc);
                if (cover == null) {
                    cover = contentExtractor.extractFirstImageFromMarkdown(archivedBody.getBodyMarkdown());
                }
                if (cover != null) {
                    post.setCoverImageUrl(cover);
                    postChanged = true;
                }
            }
            if (postChanged) {
                postRepository.save(post);
            }
            return new LiveReExtractResult(archivedBody, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new LiveReExtractResult(archivedBody, false);
        } catch (Exception e) {
            log.warn("Could not re-extract live article {} for post {}: {}",
                    post.getCanonicalUrl(), post.getId(), e.getMessage());
            return new LiveReExtractResult(archivedBody, false);
        }
    }

    private void reExtractArchivedSnapshot(Blog blog, Post post, ArchivedBody archivedBody, boolean forceReExtract) {
        String primaryTs = archivedBody.getWaybackTimestamp().trim();
        String primaryOriginalUrl = post.getCanonicalUrl();
        List<WaybackCdxIngestionStrategy.CaptureRef> attempts = new ArrayList<>();
        attempts.add(new WaybackCdxIngestionStrategy.CaptureRef(primaryTs, primaryOriginalUrl));

        for (int idx = 0; idx < attempts.size(); idx++) {
            WaybackCdxIngestionStrategy.CaptureRef attempt = attempts.get(idx);
            String snapshotRawUrl = "https://web.archive.org/web/"
                    + attempt.timestamp()
                    + "id_/"
                    + attempt.originalUrl();
            try {
                if (idx > 0 && ingestionProperties.getWaybackDelayMs() > 0) {
                    Thread.sleep(Math.min(500L, ingestionProperties.getWaybackDelayMs()));
                }
                String html = httpClient.fetchUtf8(snapshotRawUrl);
                Document doc = Jsoup.parse(html, attempt.originalUrl());
                ContentExtractor.ExtractedContent extracted = contentExtractor.extractFromHtml(
                        attempt.originalUrl(), html, blog.getExtractionConfig(), false);

                int existingWords = post.getWordCount() != null ? post.getWordCount() : 0;
                boolean hasVisualOrEmbed = extracted.markdown().contains("![")
                        || VideoEmbed.countInMarkdown(extracted.markdown()) > 0
                        || AudioEmbed.countInMarkdown(extracted.markdown()) > 0;
                boolean acceptable = forceReExtract
                        ? (!extracted.markdown().isBlank() && (extracted.wordCount() >= 10 || hasVisualOrEmbed))
                        : (!extracted.markdown().isBlank() && (extracted.wordCount() >= existingWords / 2 || hasVisualOrEmbed));

                if (acceptable) {
                    boolean postChanged = false;
                    archivedBody.setBodyMarkdown(extracted.markdown());
                    if (!attempt.timestamp().equals(archivedBody.getWaybackTimestamp())) {
                        archivedBody.setWaybackTimestamp(attempt.timestamp());
                        post.setWaybackUrl("https://web.archive.org/web/" + attempt.timestamp() + "/" + attempt.originalUrl());
                        postChanged = true;
                    }
                    archivedBodyRepository.save(archivedBody);

                    if (forceReExtract) {
                        post.setRawText(extracted.plainText());
                        post.setExcerpt(extracted.excerpt());
                        post.setWordCount(extracted.wordCount());
                        postChanged = true;
                    }
                    if (post.getCurationStatus() == CurationStatus.PENDING) {
                        NoteworthyEvaluator.Evaluation eval = noteworthyEvaluator.evaluate(
                                post.getTitle(),
                                archivedBody.getBodyMarkdown(),
                                post.getRawText(),
                                post.getWordCount() != null ? post.getWordCount() : 0,
                                post.getTagList()
                        );
                        post.setFlaggedForReview(eval.flaggedForReview());
                        post.setReviewReason(eval.reason());
                        postChanged = true;
                    }

                    if (post.getCoverImageUrl() == null || post.getCoverImageUrl().isBlank()) {
                        String cover = contentExtractor.extractCoverImage(doc);
                        if (cover == null) {
                            cover = contentExtractor.extractFirstImageFromMarkdown(archivedBody.getBodyMarkdown());
                        }
                        if (cover != null) {
                            post.setCoverImageUrl(cover);
                            postChanged = true;
                        }
                    }

                    if (postChanged) {
                        postRepository.save(post);
                    }
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("Could not re-extract Wayback snapshot {} for post {}: {}",
                        snapshotRawUrl, post.getId(), e.getMessage());
            }

            if (idx == 0) {
                attempts.addAll(waybackStrategy.findAlternateCaptures(primaryOriginalUrl, primaryTs, 2));
            }
        }
    }

    private boolean needsMediaPreservation(Post post, ArchivedBody archivedBody) {
        String cover = post.getCoverImageUrl();
        if (cover != null && !cover.isBlank() && !cover.startsWith("/media/")) {
            return true;
        }
        if (archivedBody != null && archivedBody.getBodyMarkdown() != null) {
            String md = archivedBody.getBodyMarkdown();
            if (EXTERNAL_MARKDOWN_IMAGE.matcher(md).find() || md.contains("](data:image/")) {
                return true;
            }
            if ((cover == null || cover.isBlank()) && md.contains("(/media/")) {
                return true;
            }
        }
        return false;
    }

    private enum ReExtractMode {
        NONE,
        WAYBACK,
        LIVE
    }

    private record LiveReExtractResult(ArchivedBody archivedBody, boolean updated) {
    }

    private record BackfillCandidate(Post post, ArchivedBody archivedBody, ReExtractMode reExtractMode) {
    }

    public record BackfillSummary(Long blogId, String blogName, int processedPosts, int storedImages, int failedImages) {
    }

    public record PostRepairSummary(Long postId, String postTitle, int storedImages, int failedImages, int embedsFound, boolean reExtracted) {
    }

    public record VideoBackfillSummary(Long blogId, String blogName, int scannedPosts, int updatedPosts, int videosFound) {
    }
}

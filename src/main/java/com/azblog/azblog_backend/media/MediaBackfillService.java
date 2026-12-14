package com.azblog.azblog_backend.media;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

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

    public MediaBackfillService(BlogRepository blogRepository,
                                PostRepository postRepository,
                                ArchivedBodyRepository archivedBodyRepository,
                                MediaAssetRepository mediaAssetRepository,
                                MediaPreservationService mediaPreservationService,
                                MediaProperties mediaProperties,
                                IngestionHttpClient httpClient,
                                IngestionProperties ingestionProperties,
                                ContentExtractor contentExtractor) {
        this.blogRepository = blogRepository;
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaPreservationService = mediaPreservationService;
        this.mediaProperties = mediaProperties;
        this.httpClient = httpClient;
        this.ingestionProperties = ingestionProperties;
        this.contentExtractor = contentExtractor;
    }

    public List<BackfillSummary> backfillAll(boolean reExtractWayback) {
        return backfillAll(reExtractWayback, true);
    }

    public List<BackfillSummary> backfillAll(boolean reExtractWayback, boolean publishedOnly) {
        List<Blog> blogs = blogRepository.findAllByOrderByNameAsc();
        List<BackfillSummary> summaries = new ArrayList<>(blogs.size());
        for (Blog blog : blogs) {
            if (blog.getActivityStatus() == ActivityStatus.ACTIVE
                    && blog.getHostingMode() == HostingMode.EXTERNAL_LINK) {
                continue;
            }
            summaries.add(backfillBlog(blog.getId(), reExtractWayback, publishedOnly, 0));
        }
        return summaries;
    }

    public BackfillSummary backfillBlog(Long blogId, boolean reExtractWayback) {
        return backfillBlog(blogId, reExtractWayback, true, 0);
    }

    public BackfillSummary backfillBlog(Long blogId, boolean reExtractWayback, boolean publishedOnly, int limit) {
        Blog blog = blogRepository.findById(blogId)
                .orElseThrow(() -> new IllegalArgumentException("Blog not found: " + blogId));

        List<Post> posts = postRepository.findByBlogId(blogId);
        Set<Long> postsWithMedia = mediaAssetRepository.findPostIdsWithMediaByBlogId(blogId);

        List<BackfillCandidate> eligible = new ArrayList<>();
        for (Post post : posts) {
            if (publishedOnly
                    && post.getCurationStatus() != CurationStatus.PUBLISHED
                    && post.getCurationStatus() != CurationStatus.FEATURED) {
                continue;
            }
            ArchivedBody archivedBody = archivedBodyRepository.findById(post.getId()).orElse(null);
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
            boolean shouldReExtract = reExtractWayback && isArchivedCandidate && !postsWithMedia.contains(post.getId());

            if (shouldReExtract || needsMediaPreservation(post, archivedBody)) {
                eligible.add(new BackfillCandidate(post, archivedBody, shouldReExtract));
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
        int poolSize = Math.min(
                eligible.size(),
                isArchivedBlog ? mediaProperties.getWaybackConcurrency() : mediaProperties.getLiveConcurrency()
        );

        AtomicInteger processedPosts = new AtomicInteger();
        AtomicInteger storedImages = new AtomicInteger();
        AtomicInteger failedImages = new AtomicInteger();
        AtomicInteger waybackFetches = new AtomicInteger();
        int totalEligible = eligible.size();

        log.info("Starting media backfill for '{}': {} eligible posts (poolSize={}, publishedOnly={})",
                blog.getName(), totalEligible, poolSize, publishedOnly);

        try (ExecutorService pool = Executors.newFixedThreadPool(poolSize)) {
            List<Future<?>> futures = new ArrayList<>(totalEligible);
            for (BackfillCandidate candidate : eligible) {
                futures.add(pool.submit(() -> {
                    Post post = candidate.post();
                    ArchivedBody archivedBody = candidate.archivedBody();
                    if (candidate.shouldReExtract()) {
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
                        reExtractArchivedSnapshot(blog, post, archivedBody);
                    }

                    if (needsMediaPreservation(post, archivedBody)) {
                        MediaPreservationService.PreservationResult result =
                                mediaPreservationService.preserveMediaForPost(post, archivedBody);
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

    private void reExtractArchivedSnapshot(Blog blog, Post post, ArchivedBody archivedBody) {
        String snapshotRawUrl = "https://web.archive.org/web/"
                + archivedBody.getWaybackTimestamp().trim()
                + "id_/"
                + post.getCanonicalUrl();
        try {
            String html = httpClient.fetchUtf8(snapshotRawUrl);
            Document doc = Jsoup.parse(html, post.getCanonicalUrl());
            ContentExtractor.ExtractedContent extracted = contentExtractor.extractFromHtml(
                    post.getCanonicalUrl(), html, blog.getExtractionConfig(), false);

            int existingWords = post.getWordCount() != null ? post.getWordCount() : 0;
            if (!extracted.markdown().isBlank() && extracted.wordCount() >= existingWords / 2) {
                archivedBody.setBodyMarkdown(extracted.markdown());
                archivedBodyRepository.save(archivedBody);
            }

            if (post.getCoverImageUrl() == null || post.getCoverImageUrl().isBlank()) {
                String cover = contentExtractor.extractCoverImage(doc);
                if (cover == null) {
                    cover = contentExtractor.extractFirstImageFromMarkdown(archivedBody.getBodyMarkdown());
                }
                if (cover != null) {
                    post.setCoverImageUrl(cover);
                    postRepository.save(post);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Could not re-extract Wayback snapshot {} for post {}: {}",
                    snapshotRawUrl, post.getId(), e.getMessage());
        }
    }

    private boolean needsMediaPreservation(Post post, ArchivedBody archivedBody) {
        String cover = post.getCoverImageUrl();
        if (cover != null && !cover.isBlank() && !cover.startsWith("/media/")) {
            return true;
        }
        if (archivedBody != null && archivedBody.getBodyMarkdown() != null) {
            String md = archivedBody.getBodyMarkdown();
            if (EXTERNAL_MARKDOWN_IMAGE.matcher(md).find()) {
                return true;
            }
            if ((cover == null || cover.isBlank()) && md.contains("(/media/")) {
                return true;
            }
        }
        return false;
    }

    private record BackfillCandidate(Post post, ArchivedBody archivedBody, boolean shouldReExtract) {
    }

    public record BackfillSummary(Long blogId, String blogName, int processedPosts, int storedImages, int failedImages) {
    }
}

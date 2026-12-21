package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.FeedQueryRepository;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.TopicRef;
import com.azblog.azblog_backend.topic.TopicService;
import com.azblog.azblog_backend.web.ResourceNotFoundException;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TriageService {

    public static final int DEFAULT_PAGE_SIZE = 30;

    private final PostRepository postRepository;
    private final FeedQueryRepository feedQueryRepository;
    private final TopicService topicService;

    public TriageService(PostRepository postRepository,
                         FeedQueryRepository feedQueryRepository,
                         TopicService topicService) {
        this.postRepository = postRepository;
        this.feedQueryRepository = feedQueryRepository;
        this.topicService = topicService;
    }

    @Transactional(readOnly = true)
    public FeedPage<TriagePostView> getPostsPage(CurationStatus status, String author, int requestedPage) {
        return getPostsPage(status, author, requestedPage, DEFAULT_PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public FeedPage<TriagePostView> getPostsPage(CurationStatus status, String author, int requestedPage, int pageSize) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        long totalCount = cleanAuthor == null
                ? postRepository.countByCurationStatus(status)
                : postRepository.countByCurationStatusAndEffectiveAuthor(status, cleanAuthor);

        int totalPages = totalCount == 0 ? 1 : (int) ((totalCount + safeSize - 1) / safeSize);
        int currentPage = Math.max(1, Math.min(requestedPage, totalPages));

        if (totalCount == 0) {
            return new FeedPage<>(List.of(), 0, 1, safeSize, 1, List.of(1));
        }

        PageRequest pageable = PageRequest.of(currentPage - 1, safeSize);
        List<Long> ids = cleanAuthor == null
                ? postRepository.findTriagePostIdsByStatus(status, pageable)
                : postRepository.findTriagePostIdsByStatusAndEffectiveAuthor(status, cleanAuthor, pageable);

        List<TriagePostView> posts = loadTriagePostsInOrder(ids);
        return new FeedPage<>(posts, totalCount, currentPage, safeSize, totalPages,
                FeedPage.buildPageNumbers(currentPage, totalPages));
    }

    /**
     * Finds the next readable (archived mirror) post ID in the given triage queue
     * after {@code currentPostId}, or the first other readable post in the queue if
     * {@code currentPostId} is at the end (or already moved out of that status).
     */
    @Transactional(readOnly = true)
    public Optional<Long> findNextReadablePostId(CurationStatus status, String author, Long currentPostId) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        List<Long> ids = cleanAuthor == null
                ? postRepository.findReadableTriagePostIdsByStatus(status)
                : postRepository.findReadableTriagePostIdsByStatusAndEffectiveAuthor(status, cleanAuthor);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        int idx = ids.indexOf(currentPostId);
        if (idx >= 0) {
            if (idx + 1 < ids.size()) {
                return Optional.of(ids.get(idx + 1));
            }
            if (idx > 0) {
                return Optional.of(ids.get(0));
            }
            return Optional.empty();
        }
        for (Long id : ids) {
            if (!id.equals(currentPostId)) {
                return Optional.of(id);
            }
        }
        return Optional.empty();
    }

    private List<TriagePostView> loadTriagePostsInOrder(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, FeedQueryRepository.PostProjectionRow> byId = feedQueryRepository.findPostProjectionsByIds(ids)
                .stream()
                .collect(Collectors.toMap(FeedQueryRepository.PostProjectionRow::id, Function.identity()));
        if (byId.isEmpty()) {
            return List.of();
        }

        TopicService.TopicAssignments assignments = topicService.getTopicAssignmentsByPostIds(byId.keySet());
        List<TriagePostView> ordered = new ArrayList<>(byId.size());
        for (Long id : ids) {
            FeedQueryRepository.PostProjectionRow row = byId.get(id);
            if (row == null) {
                continue;
            }
            List<TopicRef> topics = assignments.topicsByPostId().getOrDefault(id, List.of());
            boolean manual = assignments.manualPostIds().contains(id);
            ordered.add(new TriagePostView(
                    row.id(),
                    row.blog(),
                    row.title(),
                    row.canonicalUrl(),
                    row.waybackUrl(),
                    row.displayAuthor(),
                    row.hasDistinctAuthor(),
                    row.effectivePublishedAt(),
                    row.excerpt(),
                    row.curatorNote(),
                    row.wordCount(),
                    row.curationStatus(),
                    row.flaggedForReview(),
                    row.reviewReason(),
                    row.effectiveHostingMode(),
                    topics,
                    manual
            ));
        }
        return ordered;
    }

    @Transactional(readOnly = true)
    public Map<CurationStatus, Long> getStatusCounts() {
        return getStatusCounts(null);
    }

    @Transactional(readOnly = true)
    public Map<CurationStatus, Long> getStatusCounts(String author) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        Map<CurationStatus, Long> counts = new EnumMap<>(CurationStatus.class);
        for (CurationStatus status : CurationStatus.values()) {
            counts.put(status, 0L);
        }
        List<Object[]> rows = cleanAuthor == null
                ? postRepository.countGroupedByCurationStatus()
                : postRepository.countGroupedByCurationStatusAndEffectiveAuthor(cleanAuthor);
        for (Object[] row : rows) {
            if (row[0] instanceof CurationStatus st) {
                counts.put(st, ((Number) row[1]).longValue());
            }
        }
        return counts;
    }

    @Transactional(readOnly = true)
    public List<AuthorOption> getAuthorsWithCounts(CurationStatus status) {
        List<Object[]> rows = postRepository.findDistinctAuthorsWithCountsByStatus(status);
        List<AuthorOption> options = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            if (row[0] != null) {
                options.add(new AuthorOption(row[0].toString(), ((Number) row[1]).longValue()));
            }
        }
        return options;
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> getPostCountsByBlog() {
        Map<Long, Long> counts = new java.util.HashMap<>();
        for (Object[] row : postRepository.countAllPostsByBlog()) {
            if (row[0] != null && row[1] != null) {
                counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
        }
        return counts;
    }

    @Transactional
    @CacheEvict(cacheNames = {
            CacheConfig.DAILY_RANKED_FEED,
            CacheConfig.PUBLIC_TOPIC_SUMMARIES,
            CacheConfig.SITEMAP_XML,
            CacheConfig.RSS_FEED_XML
    }, allEntries = true)
    public Post updateStatus(Long postId, CurationStatus newStatus, String curatorNote) {
        Post post = postRepository.findByIdWithBlog(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post not found: " + postId));
        post.setCurationStatus(newStatus);
        if (curatorNote != null) {
            String trimmed = curatorNote.trim();
            post.setCuratorNote(trimmed.isEmpty() ? null : trimmed);
        }
        return postRepository.save(post);
    }

    @Transactional
    public Post updateTags(Long postId, String rawTagsCsv) {
        Post post = postRepository.findByIdWithBlog(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Post not found: " + postId));
        if (rawTagsCsv == null || rawTagsCsv.isBlank()) {
            post.setTags(null);
        } else {
            String[] parts = rawTagsCsv.split("[,;\\r\\n]+");
            List<String> cleaned = new ArrayList<>();
            java.util.Set<String> seenLower = new java.util.HashSet<>();
            for (String part : parts) {
                String tag = part.trim();
                if (!tag.isEmpty()) {
                    String key = tag.toLowerCase(java.util.Locale.ROOT);
                    if (seenLower.add(key)) {
                        cleaned.add(tag);
                    }
                }
            }
            post.setTags(cleaned.isEmpty() ? null : cleaned.toArray(new String[0]));
        }
        return postRepository.save(post);
    }

    public record AuthorOption(String name, long postCount) {
    }
}

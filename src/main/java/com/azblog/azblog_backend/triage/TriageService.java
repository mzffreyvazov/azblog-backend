package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class TriageService {

    public static final int DEFAULT_PAGE_SIZE = 30;

    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final TopicService topicService;

    public TriageService(PostRepository postRepository,
                         ArchivedBodyRepository archivedBodyRepository,
                         TopicService topicService) {
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.topicService = topicService;
    }

    @Transactional(readOnly = true)
    public FeedPage getPostsPage(CurationStatus status, String author, int requestedPage) {
        return getPostsPage(status, author, requestedPage, DEFAULT_PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public FeedPage getPostsPage(CurationStatus status, String author, int requestedPage, int pageSize) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        long totalCount = cleanAuthor == null
                ? postRepository.countByCurationStatus(status)
                : postRepository.countByCurationStatusAndEffectiveAuthor(status, cleanAuthor);

        int totalPages = totalCount == 0 ? 1 : (int) ((totalCount + safeSize - 1) / safeSize);
        int currentPage = Math.max(1, Math.min(requestedPage, totalPages));

        if (totalCount == 0) {
            return new FeedPage(List.of(), 0, 1, safeSize, 1, List.of(1));
        }

        PageRequest pageable = PageRequest.of(currentPage - 1, safeSize);
        List<Long> ids = cleanAuthor == null
                ? postRepository.findTriagePostIdsByStatus(status, pageable)
                : postRepository.findTriagePostIdsByStatusAndEffectiveAuthor(status, cleanAuthor, pageable);

        List<Post> posts = hydratePostsInOrder(ids);
        return new FeedPage(posts, totalCount, currentPage, safeSize, totalPages,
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

    private List<Post> hydratePostsInOrder(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Post> fetched = postRepository.findAllByIdInWithBlog(ids);
        Map<Long, Post> byId = new HashMap<>(fetched.size() * 2);
        for (Post p : fetched) {
            byId.put(p.getId(), p);
        }
        List<Post> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Post p = byId.get(id);
            if (p != null) {
                ordered.add(p);
            }
        }
        Set<Long> archivedIds = archivedBodyRepository.findPostIdsWithBody(ids);
        Map<Long, List<Topic>> topicsByPostId = topicService.getTopicsByPostIds(ids);
        for (Post post : ordered) {
            post.setEffectiveHostingMode(
                    PostService.resolveEffectiveHostingMode(post, archivedIds.contains(post.getId())));
            post.setCanonicalTopics(topicsByPostId.getOrDefault(post.getId(), List.of()));
        }
        return ordered;
    }

    @Transactional(readOnly = true)
    public List<Post> getPostsByStatus(CurationStatus status) {
        return getPostsByStatusAndAuthor(status, null);
    }

    @Transactional(readOnly = true)
    public List<Post> getPostsByStatusAndAuthor(CurationStatus status, String author) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        List<Post> posts = cleanAuthor == null
                ? postRepository.findByCurationStatusWithBlog(status)
                : postRepository.findByCurationStatusAndEffectiveAuthorWithBlog(status, cleanAuthor);
        if (!posts.isEmpty()) {
            List<Long> ids = posts.stream().map(Post::getId).toList();
            Set<Long> archivedIds = archivedBodyRepository.findPostIdsWithBody(ids);
            Map<Long, List<Topic>> topicsByPostId = topicService.getTopicsByPostIds(ids);
            for (Post post : posts) {
                post.setEffectiveHostingMode(
                        PostService.resolveEffectiveHostingMode(post, archivedIds.contains(post.getId())));
                post.setCanonicalTopics(topicsByPostId.getOrDefault(post.getId(), List.of()));
            }
        }
        return posts;
    }

    @Transactional(readOnly = true)
    public Set<Long> getManualTopicPostIds(List<Post> posts) {
        if (posts == null || posts.isEmpty()) {
            return Set.of();
        }
        return topicService.getManualTopicPostIds(posts.stream().map(Post::getId).toList());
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

    @Transactional
    public Post updateStatus(Long postId, CurationStatus newStatus, String curatorNote) {
        Post post = postRepository.findByIdWithBlog(postId)
                .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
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
                .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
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

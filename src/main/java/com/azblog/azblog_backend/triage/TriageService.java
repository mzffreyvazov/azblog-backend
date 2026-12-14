package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class TriageService {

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
            long count = cleanAuthor == null
                    ? postRepository.countByCurationStatus(status)
                    : postRepository.countByCurationStatusAndEffectiveAuthor(status, cleanAuthor);
            counts.put(status, count);
        }
        return counts;
    }

    @Transactional(readOnly = true)
    public List<AuthorOption> getAuthorsWithCounts() {
        List<Object[]> rows = postRepository.findDistinctAuthorsWithCounts();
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

    public record AuthorOption(String name, long postCount) {
    }
}

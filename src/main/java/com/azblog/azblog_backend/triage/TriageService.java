package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class TriageService {

    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;

    public TriageService(PostRepository postRepository, ArchivedBodyRepository archivedBodyRepository) {
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
    }

    @Transactional(readOnly = true)
    public List<Post> getPostsByStatus(CurationStatus status) {
        List<Post> posts = postRepository.findByCurationStatusWithBlog(status);
        if (!posts.isEmpty()) {
            List<Long> ids = posts.stream().map(Post::getId).toList();
            Set<Long> archivedIds = archivedBodyRepository.findPostIdsWithBody(ids);
            for (Post post : posts) {
                post.setEffectiveHostingMode(
                        PostService.resolveEffectiveHostingMode(post, archivedIds.contains(post.getId())));
            }
        }
        return posts;
    }

    @Transactional(readOnly = true)
    public Map<CurationStatus, Long> getStatusCounts() {
        Map<CurationStatus, Long> counts = new EnumMap<>(CurationStatus.class);
        for (CurationStatus status : CurationStatus.values()) {
            counts.put(status, postRepository.countByCurationStatus(status));
        }
        return counts;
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
}

package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class TriageService {

    private final PostRepository postRepository;

    public TriageService(PostRepository postRepository) {
        this.postRepository = postRepository;
    }

    @Transactional(readOnly = true)
    public List<Post> getPostsByStatus(CurationStatus status) {
        return postRepository.findByCurationStatusWithBlog(status);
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

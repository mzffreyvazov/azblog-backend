package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * Idempotently links existing posts to unified {@link Author} entities and
 * backfills canonical topic classifications on startup.
 */
@Component
@Order(3)
public class Sprint2BackfillRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Sprint2BackfillRunner.class);

    private final PostRepository postRepository;
    private final AuthorResolutionService authorResolutionService;
    private final ContentExtractor contentExtractor;
    private final TopicService topicService;

    public Sprint2BackfillRunner(PostRepository postRepository,
                                 AuthorResolutionService authorResolutionService,
                                 ContentExtractor contentExtractor,
                                 TopicService topicService) {
        this.postRepository = postRepository;
        this.authorResolutionService = authorResolutionService;
        this.contentExtractor = contentExtractor;
        this.topicService = topicService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int linkedAuthors = backfillAuthors();
        int classifiedTopics = topicService.classifyMissingPosts();
        if (linkedAuthors > 0 || classifiedTopics > 0) {
            log.info("Sprint 2 backfill complete: linkedAuthors={}, classifiedTopics={}",
                    linkedAuthors, classifiedTopics);
        }
    }

    private int backfillAuthors() {
        List<Post> posts = postRepository.findAllWithBlog();
        int updated = 0;
        for (Post post : posts) {
            if (post.getAuthorEntity() != null) {
                continue;
            }
            if (post.getAuthor() != null && contentExtractor.isGenericAuthor(post.getAuthor())) {
                post.setAuthor(null);
                if (post.getBlog() != null && post.getBlog().getDefaultAuthor() != null) {
                    post.setAuthorEntity(post.getBlog().getDefaultAuthor());
                    post.setAuthor(post.getBlog().getDefaultAuthor().getDisplayName());
                }
                postRepository.save(post);
                updated++;
                continue;
            }
            Author resolved = authorResolutionService.resolveForPost(post.getAuthor(), post.getBlog());
            if (resolved != null) {
                post.setAuthorEntity(resolved);
                if (!Objects.equals(post.getAuthor(), resolved.getDisplayName())) {
                    post.setAuthor(resolved.getDisplayName());
                }
                postRepository.save(post);
                updated++;
            }
        }
        return updated;
    }
}

package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;

/**
 * Idempotently links existing posts missing an {@link Author} entity and
 * backfills missing topic classifications in bounded batches on startup.
 */
@Component
@Order(3)
@ConditionalOnProperty(prefix = "azblog.backfill", name = "on-startup", havingValue = "true", matchIfMissing = true)
public class Sprint2BackfillRunner implements ApplicationRunner {

    static final int BATCH_SIZE = 200;
    private static final Logger log = LoggerFactory.getLogger(Sprint2BackfillRunner.class);

    private final PostRepository postRepository;
    private final AuthorResolutionService authorResolutionService;
    private final ContentExtractor contentExtractor;
    private final TopicService topicService;
    private final TransactionTemplate transactionTemplate;

    public Sprint2BackfillRunner(PostRepository postRepository,
                                 AuthorResolutionService authorResolutionService,
                                 ContentExtractor contentExtractor,
                                 TopicService topicService,
                                 TransactionTemplate transactionTemplate) {
        this.postRepository = postRepository;
        this.authorResolutionService = authorResolutionService;
        this.contentExtractor = contentExtractor;
        this.topicService = topicService;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        int linkedAuthors = backfillAuthors();
        int classifiedTopics = topicService.classifyMissingPosts();
        if (linkedAuthors > 0 || classifiedTopics > 0) {
            log.info("Sprint 2 backfill complete: linkedAuthors={}, classifiedTopics={}",
                    linkedAuthors, classifiedTopics);
        }
    }

    int backfillAuthors() {
        int updated = 0;
        long afterId = 0L;
        while (true) {
            long cursor = afterId;
            BatchResult batch = transactionTemplate.execute(status -> backfillAuthorBatch(cursor));
            if (batch == null || batch.fetchedCount() == 0) {
                break;
            }
            updated += batch.updatedCount();
            if (batch.fetchedCount() < BATCH_SIZE) {
                break;
            }
            afterId = batch.lastId();
        }
        return updated;
    }

    private BatchResult backfillAuthorBatch(long afterId) {
        List<Long> ids = postRepository.findIdsWithoutAuthorAfter(afterId, PageRequest.of(0, BATCH_SIZE));
        if (ids.isEmpty()) {
            return new BatchResult(0, 0, afterId);
        }
        List<Post> posts = postRepository.findAllByIdInWithBlog(ids);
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
        return new BatchResult(ids.size(), updated, ids.get(ids.size() - 1));
    }

    private record BatchResult(int fetchedCount, int updatedCount, long lastId) {
    }
}

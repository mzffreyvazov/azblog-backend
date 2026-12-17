package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.author.AuthorResolutionService;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.media.MediaPreservationService;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IngestionOrchestratorTest {

    @Test
    void isolatesPerPostFailuresAndPreservesMediaStrictlyOutsideTransaction() {
        BlogRepository blogRepository = mock(BlogRepository.class);
        PostRepository postRepository = mock(PostRepository.class);
        ArchivedBodyRepository archivedBodyRepository = mock(ArchivedBodyRepository.class);
        NoteworthyEvaluator noteworthyEvaluator = mock(NoteworthyEvaluator.class);
        ContentExtractor contentExtractor = mock(ContentExtractor.class);
        MediaPreservationService mediaPreservationService = mock(MediaPreservationService.class);
        WaybackCdxIngestionStrategy waybackStrategy = mock(WaybackCdxIngestionStrategy.class);
        AuthorResolutionService authorResolutionService = mock(AuthorResolutionService.class);
        TopicService topicService = mock(TopicService.class);

        AtomicBoolean insideTx = new AtomicBoolean(false);
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                insideTx.set(true);
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
                insideTx.set(false);
            }

            @Override
            public void rollback(TransactionStatus status) {
                insideTx.set(false);
            }
        };
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        Blog blog = new Blog();
        blog.setName("Test Blog");
        blog.setSlug("test-blog");
        blog.setBaseUrl("https://example.az/");
        blog.setIngestMethod(IngestMethod.RSS);
        blog.setHostingMode(HostingMode.ARCHIVED_MIRROR);
        blog.setRequiresTriage(false);

        when(blogRepository.findById(1L)).thenReturn(Optional.of(blog));
        when(postRepository.findByBlogId(1L)).thenReturn(List.of());
        when(postRepository.existsByCanonicalUrl(any())).thenReturn(false);
        when(postRepository.existsBySlug(any())).thenReturn(false);
        when(contentExtractor.isGenericAuthor(any())).thenReturn(false);
        when(authorResolutionService.resolveForPost(any(), any())).thenReturn(null);

        when(postRepository.save(any(Post.class))).thenAnswer(inv -> {
            assertThat(insideTx.get()).isTrue();
            Post p = inv.getArgument(0);
            if ("Broken Post".equals(p.getTitle())) {
                throw new IllegalStateException("Simulated DB constraint error");
            }
            return p;
        });
        when(archivedBodyRepository.save(any(ArchivedBody.class))).thenAnswer(inv -> {
            assertThat(insideTx.get()).isTrue();
            return inv.getArgument(0);
        });
        when(mediaPreservationService.preserveMediaForPost(any(), any())).thenAnswer(inv -> {
            assertThat(insideTx.get()).isFalse();
            return new MediaPreservationService.PreservationResult(1, 0);
        });

        OffsetDateTime pub = OffsetDateTime.of(2020, 5, 1, 10, 0, 0, 0, ZoneOffset.UTC);
        RawPost good1 = new RawPost("First Post", "https://example.az/p1", null, null, "Ali",
                null, pub, "ex1", "raw1", "body 1", 10, List.of());
        RawPost broken = new RawPost("Broken Post", "https://example.az/p2", null, null, "Ali",
                null, pub.plusDays(1), "ex2", "raw2", "body 2", 10, List.of());
        RawPost good3 = new RawPost("Third Post", "https://example.az/p3", null, null, "Ali",
                null, pub.plusDays(2), "ex3", "raw3", "body 3", 10, List.of());

        IngestionStrategy stubStrategy = new IngestionStrategy() {
            @Override
            public boolean supports(IngestMethod method) {
                return method == IngestMethod.RSS;
            }

            @Override
            public List<RawPost> fetch(Blog b, Set<String> existingCanonicalUrls) {
                return List.of(good1, broken, good3);
            }
        };

        IngestionOrchestrator orchestrator = new IngestionOrchestrator(
                blogRepository,
                postRepository,
                archivedBodyRepository,
                List.of(stubStrategy),
                new IngestionProperties(),
                noteworthyEvaluator,
                contentExtractor,
                mediaPreservationService,
                waybackStrategy,
                authorResolutionService,
                topicService,
                txTemplate
        );

        IngestionResult result = orchestrator.ingestBlog(1L);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.fetchedCount()).isEqualTo(3);
        assertThat(result.savedCount()).isEqualTo(2);
        assertThat(result.failedPostCount()).isEqualTo(1);
        assertThat(insideTx.get()).isFalse();
        verify(topicService, times(2)).classifyAndSave(any(Post.class), eq(false));
        verify(mediaPreservationService, times(2)).preserveMediaForPost(any(Post.class), any(ArchivedBody.class));
        verify(blogRepository).save(blog);
    }
}

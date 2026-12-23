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

    @Test
    void upgradesTruncatedWaybackPostsInPlaceAndRescuesTruncatedRejectedPosts() {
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
        org.springframework.test.util.ReflectionTestUtils.setField(blog, "id", 57L);
        blog.setName("Natiq Ədilov");
        blog.setBaseUrl("http://natig-adilov.blogspot.com/");
        blog.setIngestMethod(IngestMethod.WAYBACK_CDX);
        blog.setHostingMode(HostingMode.ARCHIVED_MIRROR);
        blog.setRequiresTriage(true);

        Post pendingTruncated = new Post();
        org.springframework.test.util.ReflectionTestUtils.setField(pendingTruncated, "id", 4906L);
        pendingTruncated.setBlog(blog);
        pendingTruncated.setTitle("İran səfiri");
        pendingTruncated.setCanonicalUrl("http://natig-adilov.blogspot.com/2014/05/iran-sfiri.html");
        pendingTruncated.setRawText("Möhsün Pak Ayini İran İslam Respublikasının ən zəif kadrıdır, yəqin onlara beləsi sərf e...");
        pendingTruncated.setWordCount(14);
        pendingTruncated.setCurationStatus(com.azblog.azblog_backend.post.CurationStatus.PENDING);

        Post rejectedTruncated = new Post();
        org.springframework.test.util.ReflectionTestUtils.setField(rejectedTruncated, "id", 4907L);
        rejectedTruncated.setBlog(blog);
        rejectedTruncated.setTitle("Rədd edilmiş yarımçıq");
        rejectedTruncated.setCanonicalUrl("http://natig-adilov.blogspot.com/2015/03/yarimciq.html");
        rejectedTruncated.setRawText("Bu mətn yarımçıq idi və əvvəlcə rədd edilmişdi...");
        rejectedTruncated.setWordCount(8);
        rejectedTruncated.setCurationStatus(com.azblog.azblog_backend.post.CurationStatus.REJECTED);

        String fullText = "Tam bərpa edilmiş məqalə mətni. ".repeat(30);
        Post rejectedFull = new Post();
        org.springframework.test.util.ReflectionTestUtils.setField(rejectedFull, "id", 4908L);
        rejectedFull.setBlog(blog);
        rejectedFull.setTitle("Rədd edilmiş tam yazı");
        rejectedFull.setCanonicalUrl("http://natig-adilov.blogspot.com/2011/08/tam-redd.html");
        rejectedFull.setRawText(fullText);
        rejectedFull.setWordCount(150);
        rejectedFull.setCurationStatus(com.azblog.azblog_backend.post.CurationStatus.REJECTED);

        when(blogRepository.findById(57L)).thenReturn(Optional.of(blog));
        when(postRepository.findByBlogId(57L)).thenReturn(List.of(pendingTruncated, rejectedTruncated, rejectedFull));
        when(postRepository.findById(4906L)).thenReturn(Optional.of(pendingTruncated));
        when(postRepository.findById(4907L)).thenReturn(Optional.of(rejectedTruncated));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));
        when(archivedBodyRepository.findById(4906L)).thenReturn(Optional.empty());
        when(archivedBodyRepository.findById(4907L)).thenReturn(Optional.empty());
        when(archivedBodyRepository.save(any(ArchivedBody.class))).thenAnswer(inv -> inv.getArgument(0));
        when(noteworthyEvaluator.evaluate(any(), any(), any(), any(Integer.class), any()))
                .thenReturn(new NoteworthyEvaluator.Evaluation(false, null));

        OffsetDateTime pub = OffsetDateTime.of(2014, 5, 30, 14, 20, 0, 0, ZoneOffset.UTC);
        RawPost recoveredPending = new RawPost("İran səfiri", pendingTruncated.getCanonicalUrl(),
                "https://web.archive.org/web/20161205181121/" + pendingTruncated.getCanonicalUrl(),
                "20161205181121", "Natiq Ədilov", null, pub, "excerpt", fullText, fullText, 150, List.of("siyasət"));
        RawPost recoveredRejected = new RawPost("Rədd edilmiş yarımçıq", rejectedTruncated.getCanonicalUrl(),
                "https://web.archive.org/web/20161205181121/" + rejectedTruncated.getCanonicalUrl(),
                "20161205181121", "Natiq Ədilov", null, pub, "excerpt", fullText, fullText, 150, List.of());

        Set<String> capturedSkipUrls = new java.util.HashSet<>();
        IngestionStrategy stubWayback = new IngestionStrategy() {
            @Override
            public boolean supports(IngestMethod method) {
                return method == IngestMethod.WAYBACK_CDX;
            }

            @Override
            public List<RawPost> fetch(Blog b, Set<String> existingCanonicalUrls) {
                capturedSkipUrls.addAll(existingCanonicalUrls);
                return List.of(recoveredPending, recoveredRejected);
            }
        };

        IngestionOrchestrator orchestrator = new IngestionOrchestrator(
                blogRepository,
                postRepository,
                archivedBodyRepository,
                List.of(stubWayback),
                new IngestionProperties(),
                noteworthyEvaluator,
                contentExtractor,
                mediaPreservationService,
                waybackStrategy,
                authorResolutionService,
                topicService,
                txTemplate
        );

        IngestionResult result = orchestrator.ingestBlog(57L, 0);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.savedCount()).isEqualTo(0);
        assertThat(result.upgradedCount()).isEqualTo(2);
        assertThat(capturedSkipUrls).containsExactly(rejectedFull.getCanonicalUrl());
        assertThat(pendingTruncated.getCurationStatus()).isEqualTo(com.azblog.azblog_backend.post.CurationStatus.PUBLISHED);
        assertThat(pendingTruncated.getRawText()).isEqualTo(fullText);
        assertThat(rejectedTruncated.getCurationStatus()).isEqualTo(com.azblog.azblog_backend.post.CurationStatus.PUBLISHED);
        assertThat(rejectedFull.getCurationStatus()).isEqualTo(com.azblog.azblog_backend.post.CurationStatus.REJECTED);
        assertThat(insideTx.get()).isFalse();
        verify(mediaPreservationService, times(2)).preserveMediaForPost(any(Post.class), any(ArchivedBody.class), eq(true));
    }
}

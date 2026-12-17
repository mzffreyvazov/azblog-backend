package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Sprint2BackfillRunnerTest {

    @Test
    void backfillAuthorsPaginatesByKeysetEvenWhenPostsAreUnresolvable() {
        PostRepository postRepository = mock(PostRepository.class);
        AuthorResolutionService authorResolutionService = mock(AuthorResolutionService.class);
        ContentExtractor contentExtractor = mock(ContentExtractor.class);
        TopicService topicService = mock(TopicService.class);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionTemplate transactionTemplate = new TransactionTemplate(txManager);

        List<Long> batch1Ids = LongStream.rangeClosed(1, Sprint2BackfillRunner.BATCH_SIZE).boxed().toList();
        List<Long> batch2Ids = List.of(201L);

        when(postRepository.findIdsWithoutAuthorAfter(0L, PageRequest.of(0, Sprint2BackfillRunner.BATCH_SIZE)))
                .thenReturn(batch1Ids);
        when(postRepository.findIdsWithoutAuthorAfter(200L, PageRequest.of(0, Sprint2BackfillRunner.BATCH_SIZE)))
                .thenReturn(batch2Ids);

        Post unresolvablePost = new Post();
        unresolvablePost.setAuthor("Naməlum");
        Post resolvablePost = new Post();
        resolvablePost.setAuthor("Əli Novruzov");

        Author resolvedAuthor = new Author();
        resolvedAuthor.setDisplayName("Əli Novruzov");

        when(postRepository.findAllByIdInWithBlog(batch1Ids)).thenReturn(List.of(unresolvablePost));
        when(postRepository.findAllByIdInWithBlog(batch2Ids)).thenReturn(List.of(resolvablePost));
        when(contentExtractor.isGenericAuthor(any())).thenReturn(false);
        when(authorResolutionService.resolveForPost(eq("Naməlum"), any())).thenReturn(null);
        when(authorResolutionService.resolveForPost(eq("Əli Novruzov"), any())).thenReturn(resolvedAuthor);

        Sprint2BackfillRunner runner = new Sprint2BackfillRunner(
                postRepository, authorResolutionService, contentExtractor, topicService, transactionTemplate);

        runner.run(null);

        verify(postRepository).findIdsWithoutAuthorAfter(0L, PageRequest.of(0, Sprint2BackfillRunner.BATCH_SIZE));
        verify(postRepository).findIdsWithoutAuthorAfter(200L, PageRequest.of(0, Sprint2BackfillRunner.BATCH_SIZE));
        verify(postRepository, times(1)).save(resolvablePost);
        verify(topicService).classifyMissingPosts();
        assertThat(resolvablePost.getAuthorEntity()).isSameAs(resolvedAuthor);
    }

    @Test
    void backfillRunnerIsDisabledWhenOnStartupIsFalse() {
        new ApplicationContextRunner()
                .withUserConfiguration(Sprint2BackfillRunner.class)
                .withBean(PostRepository.class, () -> mock(PostRepository.class))
                .withBean(AuthorResolutionService.class, () -> mock(AuthorResolutionService.class))
                .withBean(ContentExtractor.class, () -> mock(ContentExtractor.class))
                .withBean(TopicService.class, () -> mock(TopicService.class))
                .withBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class))
                .withPropertyValues("azblog.backfill.on-startup=false")
                .run(context -> assertThat(context).doesNotHaveBean(Sprint2BackfillRunner.class));
    }
}

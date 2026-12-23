package com.azblog.azblog_backend.topic;

import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicServiceTest {

    @Test
    void classifyAndSaveBatchDiffsRuleAssignmentsWithoutBulkDeletingUnchangedRows() {
        TopicRepository topicRepository = mock(TopicRepository.class);
        PostTopicRepository postTopicRepository = mock(PostTopicRepository.class);
        PostRepository postRepository = mock(PostRepository.class);
        TopicClassifier classifier = mock(TopicClassifier.class);
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);

        Topic siyaset = topic(1L, "siyaset", "Siyasət", 10);
        Topic cemiyyet = topic(2L, "cemiyyet", "Cəmiyyət", 20);
        Topic tarix = topic(3L, "tarix", "Tarix", 30);

        Post unchangedPost = new Post();
        ReflectionTestUtils.setField(unchangedPost, "id", 100L);
        unchangedPost.setTitle("Siyasi məqalə");

        Post changedPost = new Post();
        ReflectionTestUtils.setField(changedPost, "id", 101L);
        changedPost.setTitle("Tarixi məqalə");

        Post manualPost = new Post();
        ReflectionTestUtils.setField(manualPost, "id", 102L);
        manualPost.setTitle("Əl ilə seçilmiş");

        PostTopic unchangedRule = new PostTopic(unchangedPost, siyaset, TopicAssignmentSource.RULE);
        PostTopic staleRule = new PostTopic(changedPost, cemiyyet, TopicAssignmentSource.RULE);
        PostTopic manualRule = new PostTopic(manualPost, siyaset, TopicAssignmentSource.MANUAL);

        when(topicRepository.findAllByOrderByDisplayOrderAsc()).thenReturn(List.of(siyaset, cemiyyet, tarix));
        when(postTopicRepository.findByPostIdInWithTopic(anyCollection()))
                .thenReturn(List.of(unchangedRule, staleRule, manualRule));
        when(classifier.classify(org.mockito.ArgumentMatchers.eq(unchangedPost.getTitle()), any(), any(), any(), any()))
                .thenReturn(List.of("siyaset"));
        when(classifier.classify(org.mockito.ArgumentMatchers.eq(changedPost.getTitle()), any(), any(), any(), any()))
                .thenReturn(List.of("tarix"));

        TopicService service = new TopicService(topicRepository, postTopicRepository, postRepository, classifier, txTemplate);
        int processed = service.classifyAndSaveBatch(List.of(unchangedPost, changedPost, manualPost), true);

        assertThat(processed).isEqualTo(2);
        // Never uses deleteAllInBatch (which bypasses Hibernate's 1st-level cache on assigned @EmbeddedId keys)
        verify(postTopicRepository, never()).deleteAllInBatch(any());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Iterable<PostTopic>> deletedCaptor = ArgumentCaptor.forClass(Iterable.class);
        verify(postTopicRepository).deleteAll(deletedCaptor.capture());
        assertThat(deletedCaptor.getValue()).containsExactly(staleRule);
        verify(postTopicRepository).flush();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Iterable<PostTopic>> savedCaptor = ArgumentCaptor.forClass(Iterable.class);
        verify(postTopicRepository).saveAll(savedCaptor.capture());
        assertThat(savedCaptor.getValue())
                .hasSize(1)
                .first()
                .extracting(pt -> pt.getPost().getId(), pt -> pt.getTopic().getId(), PostTopic::getSource)
                .containsExactly(101L, 3L, TopicAssignmentSource.RULE);
    }

    private Topic topic(Long id, String slug, String nameAz, int order) {
        Topic t = new Topic();
        ReflectionTestUtils.setField(t, "id", id);
        t.setSlug(slug);
        t.setNameAz(nameAz);
        t.setDisplayOrder(order);
        return t;
    }
}

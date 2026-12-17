package com.azblog.azblog_backend.topic;

import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TopicService {

    private static final int BACKFILL_BATCH_SIZE = 200;

    private static final List<CurationStatus> PUBLIC_STATUSES =
            List.of(CurationStatus.PUBLISHED, CurationStatus.FEATURED);

    private final TopicRepository topicRepository;
    private final PostTopicRepository postTopicRepository;
    private final PostRepository postRepository;
    private final TopicClassifier topicClassifier;
    private final TransactionTemplate transactionTemplate;

    public TopicService(TopicRepository topicRepository,
                        PostTopicRepository postTopicRepository,
                        PostRepository postRepository,
                        TopicClassifier topicClassifier,
                        TransactionTemplate transactionTemplate) {
        this.topicRepository = topicRepository;
        this.postTopicRepository = postTopicRepository;
        this.postRepository = postRepository;
        this.topicClassifier = topicClassifier;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public List<Topic> getAllTopics() {
        return topicRepository.findAllByOrderByDisplayOrderAsc();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CacheConfig.PUBLIC_TOPIC_SUMMARIES, key = "'all'")
    public List<TopicSummary> getPublicTopicSummaries() {
        return List.copyOf(toSummaries(topicRepository.findPublicTopicCounts(PUBLIC_STATUSES)));
    }

    @Transactional(readOnly = true)
    public List<TopicSummary> getPublicTopicSummariesForAuthor(Long authorId) {
        if (authorId == null) {
            return List.of();
        }
        return toSummaries(topicRepository.findPublicTopicCountsForAuthor(PUBLIC_STATUSES, authorId));
    }

    @Transactional(readOnly = true)
    public Map<Long, List<Topic>> getTopicsByPostIds(Collection<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<Topic>> result = new LinkedHashMap<>();
        for (PostTopic pt : postTopicRepository.findByPostIdInWithTopic(postIds)) {
            result.computeIfAbsent(pt.getPost().getId(), k -> new ArrayList<>()).add(pt.getTopic());
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Set<Long> getManualTopicPostIds(Collection<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> manualIds = new LinkedHashSet<>();
        for (PostTopic pt : postTopicRepository.findByPostIdInWithTopic(postIds)) {
            if (pt.getSource() == TopicAssignmentSource.MANUAL) {
                manualIds.add(pt.getPost().getId());
            }
        }
        return manualIds;
    }

    @Transactional(readOnly = true)
    public List<Topic> getTopicsForPost(Long postId) {
        if (postId == null) {
            return List.of();
        }
        return postTopicRepository.findByPostIdWithTopic(postId).stream()
                .map(PostTopic::getTopic)
                .toList();
    }

    @Transactional
    public void classifyAndSave(Post post, boolean overwriteRuleAssignments) {
        if (post == null || post.getId() == null) {
            return;
        }
        if (postTopicRepository.existsByPostIdAndSource(post.getId(), TopicAssignmentSource.MANUAL)) {
            return;
        }
        if (!overwriteRuleAssignments && postTopicRepository.existsByPostId(post.getId())) {
            return;
        }
        if (overwriteRuleAssignments) {
            postTopicRepository.deleteByPostIdAndSource(post.getId(), TopicAssignmentSource.RULE);
            postTopicRepository.flush();
        }

        List<String> slugs = topicClassifier.classify(
                post.getTitle(),
                post.getTagList(),
                post.getExcerpt(),
                post.getRawText(),
                post.getDisplayAuthor()
        );
        if (slugs.isEmpty()) {
            return;
        }

        Map<String, Topic> topicsBySlug = topicRepository.findBySlugIn(slugs).stream()
                .collect(Collectors.toMap(Topic::getSlug, Function.identity()));

        List<PostTopic> toSave = new ArrayList<>();
        for (String slug : slugs) {
            Topic topic = topicsBySlug.get(slug);
            if (topic != null) {
                toSave.add(new PostTopic(post, topic, TopicAssignmentSource.RULE));
            }
        }
        if (!toSave.isEmpty()) {
            postTopicRepository.saveAll(toSave);
        }
    }

    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.DAILY_RANKED_FEED, CacheConfig.PUBLIC_TOPIC_SUMMARIES}, allEntries = true)
    public Post updateManualTopics(Long postId, List<String> topicSlugs) {
        Post post = postRepository.findByIdWithBlog(postId)
                .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));

        List<PostTopic> existing = postTopicRepository.findByPostIdWithTopic(postId);
        if (!existing.isEmpty()) {
            postTopicRepository.deleteAll(existing);
            postTopicRepository.flush();
        }

        if (topicSlugs != null && !topicSlugs.isEmpty()) {
            List<String> cleanSlugs = topicSlugs.stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .distinct()
                    .toList();
            if (!cleanSlugs.isEmpty()) {
                Map<String, Topic> topicsBySlug = topicRepository.findBySlugIn(cleanSlugs).stream()
                        .collect(Collectors.toMap(Topic::getSlug, Function.identity()));
                List<PostTopic> toSave = new ArrayList<>();
                for (String slug : cleanSlugs) {
                    Topic topic = topicsBySlug.get(slug);
                    if (topic != null) {
                        toSave.add(new PostTopic(post, topic, TopicAssignmentSource.MANUAL));
                    }
                }
                if (!toSave.isEmpty()) {
                    postTopicRepository.saveAllAndFlush(toSave);
                }
            }
        }
        return post;
    }

    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.DAILY_RANKED_FEED, CacheConfig.PUBLIC_TOPIC_SUMMARIES}, allEntries = true)
    public void resetToRuleClassification(Long postId) {
        Post post = postRepository.findByIdWithBlog(postId)
                .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
        List<PostTopic> existing = postTopicRepository.findByPostIdWithTopic(postId);
        if (!existing.isEmpty()) {
            postTopicRepository.deleteAll(existing);
            postTopicRepository.flush();
        }
        classifyAndSave(post, false);
    }

    @CacheEvict(cacheNames = {CacheConfig.DAILY_RANKED_FEED, CacheConfig.PUBLIC_TOPIC_SUMMARIES}, allEntries = true, condition = "#result > 0")
    public int classifyMissingPosts() {
        int classified = 0;
        long afterId = 0L;
        while (true) {
            long cursor = afterId;
            TopicBatchResult batch = transactionTemplate.execute(status -> classifyMissingBatch(cursor));
            if (batch == null || batch.fetchedCount() == 0) {
                break;
            }
            classified += batch.classifiedCount();
            if (batch.fetchedCount() < BACKFILL_BATCH_SIZE) {
                break;
            }
            afterId = batch.lastId();
        }
        return classified;
    }

    private TopicBatchResult classifyMissingBatch(long afterId) {
        List<Long> ids = postRepository.findIdsWithoutTopicsAfter(afterId, PageRequest.of(0, BACKFILL_BATCH_SIZE));
        if (ids.isEmpty()) {
            return new TopicBatchResult(0, 0, afterId);
        }
        List<Post> posts = postRepository.findAllByIdInWithBlog(ids);
        int classified = 0;
        for (Post post : posts) {
            classifyAndSave(post, false);
            classified++;
        }
        return new TopicBatchResult(ids.size(), classified, ids.get(ids.size() - 1));
    }

    private record TopicBatchResult(int fetchedCount, int classifiedCount, long lastId) {
    }

    @Transactional
    @CacheEvict(cacheNames = {CacheConfig.DAILY_RANKED_FEED, CacheConfig.PUBLIC_TOPIC_SUMMARIES}, allEntries = true)
    public int reclassifyAllRuleBasedPosts() {
        List<Post> posts = postRepository.findAllWithBlog();
        int updated = 0;
        for (Post post : posts) {
            if (!postTopicRepository.existsByPostIdAndSource(post.getId(), TopicAssignmentSource.MANUAL)) {
                classifyAndSave(post, true);
                updated++;
            }
        }
        return updated;
    }

    private List<TopicSummary> toSummaries(List<Object[]> rows) {
        List<TopicSummary> summaries = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Topic topic = (Topic) row[0];
            long count = ((Number) row[1]).longValue();
            summaries.add(new TopicSummary(topic, count));
        }
        return summaries;
    }

    public record TopicSummary(Topic topic, long postCount) {
    }
}

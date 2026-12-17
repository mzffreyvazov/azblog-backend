package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorRepository;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic test fixture builder shared across Testcontainers-backed integration tests.
 */
public class IntegrationTestFixtures {

    private final JdbcTemplate jdbcTemplate;
    private final BlogRepository blogRepository;
    private final AuthorRepository authorRepository;
    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final TopicService topicService;
    private final CacheManager cacheManager;
    private final AtomicLong seq = new AtomicLong(1);

    public IntegrationTestFixtures(JdbcTemplate jdbcTemplate,
                                   BlogRepository blogRepository,
                                   AuthorRepository authorRepository,
                                   PostRepository postRepository,
                                   ArchivedBodyRepository archivedBodyRepository,
                                   TopicService topicService,
                                   CacheManager cacheManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.blogRepository = blogRepository;
        this.authorRepository = authorRepository;
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.topicService = topicService;
        this.cacheManager = cacheManager;
    }

    public void resetContentTables() {
        jdbcTemplate.execute("DELETE FROM post_links");
        jdbcTemplate.execute("DELETE FROM media_assets");
        jdbcTemplate.execute("DELETE FROM post_topics");
        jdbcTemplate.execute("DELETE FROM archived_bodies");
        jdbcTemplate.execute("DELETE FROM posts");
        clearCaches();
    }

    public void clearCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String name : cacheManager.getCacheNames()) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
    }

    public Blog requireBlog(String slug) {
        return blogRepository.findBySlug(slug)
                .orElseThrow(() -> new IllegalStateException("Missing seeded blog slug: " + slug));
    }

    public Author requireAuthor(String slug) {
        return authorRepository.findBySlug(slug)
                .orElseThrow(() -> new IllegalStateException("Missing seeded author slug: " + slug));
    }

    public Post createPost(Blog blog,
                           Author authorEntity,
                           String rawAuthor,
                           CurationStatus status,
                           String title,
                           String excerpt,
                           String rawText,
                           OffsetDateTime publishedAt,
                           String bodyMarkdown,
                           boolean classifyTopics) {
        long idNum = seq.getAndIncrement();
        String host = blog.getBaseUrl() != null && blog.getBaseUrl().endsWith("/")
                ? blog.getBaseUrl()
                : blog.getBaseUrl() + "/";

        Post post = new Post();
        post.setBlog(blog);
        post.setAuthorEntity(authorEntity);
        post.setAuthor(rawAuthor);
        post.setTitle(title);
        post.setSlug("test-post-" + idNum);
        post.setCanonicalUrl(host + "test-post-" + idNum);
        post.setExcerpt(excerpt);
        post.setRawText(rawText);
        post.setWordCount(rawText != null ? rawText.split("\\s+").length : 20);
        post.setPublishedAt(publishedAt);
        post.setTags(new String[]{"test"});
        post.setCurationStatus(status);
        if (status == CurationStatus.PENDING) {
            post.setFlaggedForReview(true);
            post.setReviewReason("Fixture pending review");
        }
        Post saved = postRepository.save(post);

        if (bodyMarkdown != null && !bodyMarkdown.isBlank()) {
            ArchivedBody body = new ArchivedBody();
            body.setPost(saved);
            body.setBodyMarkdown(bodyMarkdown);
            body.setWaybackTimestamp("20140101120000");
            archivedBodyRepository.save(body);
        }

        if (classifyTopics) {
            topicService.classifyAndSave(saved, false);
        }
        return saved;
    }

    public List<Post> seedPublicCorpus(int count, Blog primaryBlog, Author eliNovruzov, Author ilkinHuseynli, Author ehmedMuxtar) {
        OffsetDateTime base = OffsetDateTime.parse("2014-05-01T10:00:00Z");
        Blog secondaryBlog = requireBlog("rasional");
        java.util.ArrayList<Post> created = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Blog blog = (i % 3 == 0) ? primaryBlog : secondaryBlog;
            Author author;
            if (i % 5 == 1) {
                author = ilkinHuseynli;
            } else if (i % 5 == 2) {
                author = ehmedMuxtar;
            } else {
                author = eliNovruzov;
            }
            boolean isPoetry = (i == 0 || i == 3);
            String title = isPoetry
                    ? "Azərbaycan ədəbiyyatı və şeir ənənəsi #" + i
                    : "İctimai düşüncə və esse qeydləri #" + i;
            String excerpt = isPoetry
                    ? "Ədəbiyyat və şeir haqqında arxiv yazısı."
                    : "Tarix və cəmiyyət üzərində müşahidələr.";
            String rawText = isPoetry
                    ? "Bu yazıda Azərbaycan ədəbiyyatı, şeir dili və ədəbi tənqid haqqında danışılır."
                    : "Bu essedə cəmiyyət, tarix və mədəni yaddaş məsələləri araşdırılır.";
            String body = isPoetry
                    ? "# " + title + "\n\nAzərbaycan ədəbiyyatı və şeir haqqında ətraflı mətn."
                    : "# " + title + "\n\nMəqalənin arxivləşdirilmiş tam mətni #" + i + ".";

            created.add(createPost(
                    blog,
                    author,
                    author.getDisplayName(),
                    CurationStatus.PUBLISHED,
                    title,
                    excerpt,
                    rawText,
                    base.plusDays(i),
                    body,
                    true
            ));
        }
        return created;
    }
}

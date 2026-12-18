package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedFilter;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostCardView;
import com.azblog.azblog_backend.post.PostService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class SearchVectorIntegrationTest {

    @Autowired
    private IntegrationTestFixtures fixtures;

    @Autowired
    private PostService postService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private Blog archivedBlog;
    private Blog activeBlog;
    private Author eliAuthor;
    private Author ilkinAuthor;
    private Post bodyOnlyLitPost;
    private Post fuzzyTitleLitPost;
    private Post unlinkedAuthorPost;

    @BeforeEach
    void setUp() {
        fixtures.resetContentTables();
        archivedBlog = fixtures.requireBlog("eli-novruzov");
        activeBlog = fixtures.requireBlog("baku-research-institute");
        eliAuthor = fixtures.requireAuthor("eli-novruzov");
        ilkinAuthor = fixtures.requireAuthor("ilkin-huseynli");

        bodyOnlyLitPost = fixtures.createPost(
                archivedBlog,
                eliAuthor,
                eliAuthor.getDisplayName(),
                CurationStatus.PUBLISHED,
                "Bakı qeydləri",
                "Şəhər həyatı üzərindən müşahidələr.",
                "Bu yazıda klassik ədəbiyyatımızın yeni nəsil oxuculara təsiri araşdırılır.",
                OffsetDateTime.parse("2014-05-01T10:00:00Z"),
                "# Bakı qeydləri\n\nMətn.",
                false
        );

        fuzzyTitleLitPost = fixtures.createPost(
                activeBlog,
                ilkinAuthor,
                ilkinAuthor.getDisplayName(),
                CurationStatus.FEATURED,
                "Azərbaycan ədəbiyyatı və tənqid",
                "Müasir ədəbi proseslər.",
                "Müasir məqalə.",
                OffsetDateTime.parse("2025-05-02T10:00:00Z"),
                null,
                true
        );

        unlinkedAuthorPost = fixtures.createPost(
                activeBlog,
                null,
                "Rəşad Nadirov",
                CurationStatus.PUBLISHED,
                "Fəlsəfə və məntiq dərsləri",
                "Qısa giriş.",
                "Fəlsəfə tarixi və düşüncə məktəbləri haqqında icmal.",
                OffsetDateTime.parse("2025-05-03T10:00:00Z"),
                null,
                true
        );
    }

    @Test
    void migrationPopulatesGeneratedSearchVectorAndUsesGinIndex() {
        String isGenerated = jdbcTemplate.queryForObject(
                """
                SELECT is_generated
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'posts' AND column_name = 'search_vector'
                """,
                String.class);
        assertThat(isGenerated).isEqualTo("ALWAYS");

        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'posts'",
                String.class);
        assertThat(indexes)
                .contains("idx_posts_search_vector", "idx_posts_title_trgm")
                .doesNotContain("idx_posts_fts");

        String storedVec = jdbcTemplate.queryForObject(
                "SELECT search_vector::text FROM posts WHERE id = ?",
                String.class,
                bodyOnlyLitPost.getId());
        assertThat(storedVec).contains("edebiyyatimizin");

        List<String> planLines = transactionTemplate.execute(status -> {
            jdbcTemplate.execute("SET LOCAL enable_seqscan = off");
            return jdbcTemplate.queryForList(
                    "EXPLAIN SELECT id FROM posts WHERE search_vector @@ to_tsquery('simple', 'edebiyyat:*')",
                    String.class);
        });
        assertThat(planLines).isNotNull();
        assertThat(String.join("\n", planLines)).contains("idx_posts_search_vector");
    }

    @Test
    void searchSupportsInflectedBodyPrefixFuzzyTitleUnlinkedAuthorTopicFiltersAndPageClamping() {
        // Inflected body prefix match ("edebiyyat" -> "ədəbiyyatımızın") + title match
        FeedPage<PostCardView> litPage = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "edebiyyat"), 1, 1);
        assertThat(litPage.totalCount()).isEqualTo(2);
        assertThat(litPage.totalPages()).isEqualTo(2);
        assertThat(litPage.page()).isEqualTo(1);
        assertThat(litPage.posts()).hasSize(1);
        assertThat(litPage.posts().get(0).id()).isEqualTo(fuzzyTitleLitPost.getId());

        // Out-of-range page clamps cleanly to last page (single query + fallback clamp)
        FeedPage<PostCardView> clamped = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "edebiyyat"), 99, 1);
        assertThat(clamped.page()).isEqualTo(2);
        assertThat(clamped.totalPages()).isEqualTo(2);
        assertThat(clamped.totalCount()).isEqualTo(2);
        assertThat(clamped.posts()).extracting(PostCardView::id).containsExactly(bodyOnlyLitPost.getId());

        // Fuzzy title typo ("edebiyat" misses 1 'y' -> %> 0.35 on idx_posts_title_trgm)
        FeedPage<PostCardView> fuzzyPage = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "edebiyat"), 1, 10);
        assertThat(fuzzyPage.posts()).extracting(PostCardView::id).contains(fuzzyTitleLitPost.getId());

        // Linked author + fuzzy author typo + unlinked author fallback
        FeedPage<PostCardView> linkedAuthorFuzzy = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "Novruzv"), 1, 10);
        assertThat(linkedAuthorFuzzy.posts()).extracting(PostCardView::id).containsExactly(bodyOnlyLitPost.getId());

        FeedPage<PostCardView> unlinkedAuthorPage = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "Nadirov"), 1, 10);
        assertThat(unlinkedAuthorPage.posts()).extracting(PostCardView::id).containsExactly(unlinkedAuthorPost.getId());

        // Mode filter scopes search results cleanly
        FeedPage<PostCardView> archiveOnly = postService.getPublicFeedPage(
                new FeedFilter(HostingMode.ARCHIVED_MIRROR, null, null, null, "edebiyyat"), 1, 10);
        assertThat(archiveOnly.posts()).extracting(PostCardView::id).containsExactly(bodyOnlyLitPost.getId());
    }
}

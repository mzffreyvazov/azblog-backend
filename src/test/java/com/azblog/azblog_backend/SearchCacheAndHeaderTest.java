package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedFilter;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.FeedRankingService;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostCardView;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.PostTopic;
import com.azblog.azblog_backend.topic.PostTopicRepository;
import com.azblog.azblog_backend.topic.TopicAssignmentSource;
import com.azblog.azblog_backend.topic.TopicService;
import com.azblog.azblog_backend.triage.TriageService;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class SearchCacheAndHeaderTest {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PostService postService;

    @Autowired
    private TopicService topicService;

    @Autowired
    private TriageService triageService;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private PostTopicRepository postTopicRepository;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IntegrationTestFixtures fixtures;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .apply(springSecurity())
                .build();
        fixtures.resetContentTables();

        Blog eliBlog = fixtures.requireBlog("eli-novruzov");
        Author eli = fixtures.requireAuthor("eli-novruzov");
        Author ilkin = fixtures.requireAuthor("ilkin-huseynli");
        Author muxtar = fixtures.requireAuthor("ehmed-muxtar");
        fixtures.seedPublicCorpus(26, eliBlog, eli, ilkin, muxtar);
    }

    @Test
    void safePrefixSearchAndMixedCaseSlugFiltersSucceedWithoutSqlErrors() throws Exception {
        mockMvc.perform(get("/").param("q", "şəhər! & (bakı):*"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("site-header")));

        mockMvc.perform(get("/").param("q", "!!! --- & | ()"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Uyğun yazı tapılmadı")));

        FeedPage<PostCardView> azPrefix = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "ədəbiyy"), 1);
        assertThat(azPrefix.totalCount()).isGreaterThan(0);

        FeedPage<PostCardView> mixedCaseSlugs = postService.getPublicFeedPage(
                new FeedFilter(null, "ELI-NOVRUZOV", "EDEBIYYAT", null, null), 1);
        assertThat(mixedCaseSlugs.totalCount()).isGreaterThan(0);
    }

    @Test
    void flywayV9IndexesExistInPostgres() {
        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND indexname IN ('idx_authors_display_name_trgm', 'idx_post_links_external_pending')",
                String.class);
        assertThat(indexes).containsExactlyInAnyOrder(
                "idx_authors_display_name_trgm",
                "idx_post_links_external_pending");
    }

    @Test
    void cachesPopulateAndEvictOnTriageAndTopicMutations() {
        Cache feedCache = cacheManager.getCache(CacheConfig.DAILY_RANKED_FEED);
        Cache topicCache = cacheManager.getCache(CacheConfig.PUBLIC_TOPIC_SUMMARIES);
        assertThat(feedCache).isNotNull();
        assertThat(topicCache).isNotNull();

        feedCache.clear();
        topicCache.clear();

        String feedKey = "ALL||" + LocalDate.now(FeedRankingService.FEED_ZONE);
        FeedPage<PostCardView> page1 = postService.getPublicFeedPage(new FeedFilter(null, null, null, null, null), 1);
        assertThat(page1.posts()).isNotEmpty();

        Cache.ValueWrapper wrapper1 = feedCache.get(feedKey);
        Object cachedIdsObj = wrapper1 != null ? wrapper1.get() : null;
        assertThat(cachedIdsObj).isInstanceOf(List.class);
        FeedPage<PostCardView> page2 = postService.getPublicFeedPage(new FeedFilter(null, null, null, null, null), 2);
        assertThat(page2.posts()).isNotEmpty();
        Cache.ValueWrapper wrapper2 = feedCache.get(feedKey);
        assertThat(wrapper2 != null ? wrapper2.get() : null).isSameAs(cachedIdsObj);

        List<TopicService.TopicSummary> summaries = topicService.getPublicTopicSummaries();
        assertThat(summaries).isNotEmpty();
        assertThat(topicCache.get("all")).isNotNull();

        Post samplePost = postRepository.findAllByIdInWithBlog(
                        postRepository.findTriagePostIdsByStatus(CurationStatus.PUBLISHED, PageRequest.of(0, 1)))
                .get(0);
        CurationStatus originalStatus = samplePost.getCurationStatus();
        String originalNote = samplePost.getCuratorNote();

        triageService.updateStatus(samplePost.getId(), CurationStatus.FEATURED, originalNote);
        assertThat(feedCache.get(feedKey)).isNull();
        assertThat(topicCache.get("all")).isNull();

        triageService.updateStatus(samplePost.getId(), originalStatus, originalNote);

        // Re-populate caches, then verify updateManualTopics also evicts both
        postService.getPublicFeedPage(new FeedFilter(null, null, null, null, null), 1);
        topicService.getPublicTopicSummaries();
        assertThat(feedCache.get(feedKey)).isNotNull();
        assertThat(topicCache.get("all")).isNotNull();

        List<PostTopic> originalTopics = postTopicRepository.findByPostIdWithTopic(samplePost.getId());
        topicService.updateManualTopics(samplePost.getId(), List.of("tarix"));
        assertThat(feedCache.get(feedKey)).isNull();
        assertThat(topicCache.get("all")).isNull();

        if (originalTopics.stream().anyMatch(pt -> pt.getSource() == TopicAssignmentSource.MANUAL)) {
            topicService.updateManualTopics(samplePost.getId(),
                    originalTopics.stream().map(pt -> pt.getTopic().getSlug()).toList());
        } else {
            topicService.resetToRuleClassification(samplePost.getId());
        }
    }

    @Test
    void allRoutesRenderHeaderCleanlyWithoutBlogsHeaderParameter() throws Exception {
        PostCardView archivedPost = postService.getPublicFeedPage(
                        new FeedFilter(HostingMode.ARCHIVED_MIRROR, "eli-novruzov", null, null, null), 1, 1)
                .posts().get(0);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")));

        mockMvc.perform(get("/").param("source", "eli-novruzov"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Mənbə:")));

        mockMvc.perform(get("/saved"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")));

        mockMvc.perform(get("/authors"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")));

        mockMvc.perform(get("/authors/eli-novruzov"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")));

        mockMvc.perform(get("/posts/" + archivedPost.id()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")));

        mockMvc.perform(get("/admin/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")));

        mockMvc.perform(get("/admin/triage").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"site-header\"")))
                .andExpect(content().string(containsString("Qeydiyyatlı Mənbələr")));

        mockMvc.perform(get("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("id=\"site-header\"")));
    }

    @Test
    void curlyBraceSearchQueriesAndBookmarksSchemeGuardWorkSafely() throws Exception {
        mockMvc.perform(get("/").param("q", "{foo}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("%7Bfoo%7D")));

        mockMvc.perform(get("/").param("q", "a { b } c"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("site-header")));

        String bookmarksJs = Files.readString(
                Path.of("src/main/resources/static/js/bookmarks.js"), StandardCharsets.UTF_8);
        assertThat(bookmarksJs).contains("/^https?:\\/\\//i");
    }
}

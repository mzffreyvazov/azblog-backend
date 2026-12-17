package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.triage.TriagePostView;
import com.azblog.azblog_backend.triage.TriageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
@Transactional
class TriageWorkflowTest {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TriageService triageService;

    @Autowired
    private PostRepository postRepository;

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
        Blog rasionalBlog = fixtures.requireBlog("rasional");
        Author eli = fixtures.requireAuthor("eli-novruzov");
        Author ilkin = fixtures.requireAuthor("ilkin-huseynli");

        OffsetDateTime base = OffsetDateTime.parse("2014-06-01T10:00:00Z");
        for (int i = 0; i < 32; i++) {
            Author author = (i % 2 == 0) ? eli : ilkin;
            Blog blog = (i % 2 == 0) ? eliBlog : rasionalBlog;
            fixtures.createPost(
                    blog,
                    author,
                    author.getDisplayName(),
                    CurationStatus.PENDING,
                    "Gözləyən yazı #" + i,
                    "Triage gözləyən qısa təsvir.",
                    "Triage gözləyən məqalənin mətni #" + i + ".",
                    base.plusDays(i),
                    "# Gözləyən yazı #" + i + "\n\nOxuna bilən arxiv mətni.",
                    true
            );
        }

        for (int i = 0; i < 3; i++) {
            Author author = (i % 2 == 0) ? eli : ilkin;
            fixtures.createPost(
                    eliBlog,
                    author,
                    author.getDisplayName(),
                    CurationStatus.PUBLISHED,
                    "Dərc olunmuş yazı #" + i,
                    "Tarix və ədəbiyyat qeydi.",
                    "Tarix və ədəbiyyat mətni #" + i + ".",
                    base.plusDays(40 + i),
                    "# Dərc olunmuş yazı #" + i + "\n\nOxuna bilən məqalə mətni.",
                    true
            );
        }
    }

    @Test
    void triagePageIsPaginatedAndRendersQuickly() throws Exception {
        FeedPage<TriagePostView> page1 = triageService.getPostsPage(CurationStatus.PENDING, null, 1);
        assertThat(page1.posts().size()).isLessThanOrEqualTo(TriageService.DEFAULT_PAGE_SIZE);
        assertThat(page1.totalPages()).isEqualTo(2);

        mockMvc.perform(get("/admin/triage").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("authorFilterTrigger")))
                .andExpect(content().string(containsString("data-status-tab=\"PENDING\"")));

        mockMvc.perform(get("/admin/triage").param("page", "2").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Səhifə 2 / " + page1.totalPages())));
    }

    @Test
    void authorDropdownCountsMatchActiveCurationStatus() {
        List<TriageService.AuthorOption> pendingAuthors = triageService.getAuthorsWithCounts(CurationStatus.PENDING);
        long pendingTotal = postRepository.countByCurationStatus(CurationStatus.PENDING);

        long sumPending = pendingAuthors.stream().mapToLong(TriageService.AuthorOption::postCount).sum();
        assertThat(sumPending).isEqualTo(pendingTotal);
        for (TriageService.AuthorOption option : pendingAuthors) {
            long expected = postRepository.countByCurationStatusAndEffectiveAuthor(
                    CurationStatus.PENDING, option.name());
            assertThat(option.postCount()).isEqualTo(expected);
            assertThat(option.postCount()).isGreaterThan(0);
        }

        List<TriageService.AuthorOption> publishedAuthors = triageService.getAuthorsWithCounts(CurationStatus.PUBLISHED);
        long publishedTotal = postRepository.countByCurationStatus(CurationStatus.PUBLISHED);
        long sumPublished = publishedAuthors.stream().mapToLong(TriageService.AuthorOption::postCount).sum();
        assertThat(sumPublished).isEqualTo(publishedTotal);
    }

    @Test
    void ajaxPublishUpdatesStatusWithoutRedirect() throws Exception {
        List<Long> readablePending = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PENDING);
        assertThat(readablePending).isNotEmpty();
        Long postId = readablePending.get(0);

        mockMvc.perform(post("/admin/triage/{id}/publish", postId)
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .header("X-Requested-With", "XMLHttpRequest")
                        .param("returnStatus", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.postId").value(postId))
                .andExpect(jsonPath("$.newStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.statusCounts.PENDING").isNumber())
                .andExpect(jsonPath("$.statusCounts.PUBLISHED").isNumber());

        Post updated = postRepository.findById(postId).orElseThrow();
        assertThat(updated.getCurationStatus()).isEqualTo(CurationStatus.PUBLISHED);
    }

    @Test
    void readerShowsTriageBarAndAdvancesToNextPendingPost() throws Exception {
        List<Long> readablePending = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PENDING);
        assertThat(readablePending.size()).isGreaterThanOrEqualTo(2);

        Long firstId = readablePending.get(0);
        Optional<Long> expectedNext = triageService.findNextReadablePostId(CurationStatus.PENDING, null, firstId);
        assertThat(expectedNext).isPresent();
        assertThat(expectedNext.get()).isEqualTo(readablePending.get(1));

        mockMvc.perform(get("/posts/{id}", firstId)
                        .with(user("admin").roles("ADMIN"))
                        .param("fromTriage", "1")
                        .param("status", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("reader-triage-bar")))
                .andExpect(content().string(containsString("Triage növbəsinə qayıt")))
                .andExpect(content().string(containsString("/posts/" + expectedNext.get())));

        mockMvc.perform(post("/admin/triage/{id}/publish", firstId)
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .param("returnTo", "reader")
                        .param("returnStatus", "PENDING"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/posts/" + expectedNext.get() + "?fromTriage=1&status=PENDING*"));
    }

    @Test
    void readerInlineTopicAndTagEditingWorksAndStaysAdminOnly() throws Exception {
        List<Long> readablePublished = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PUBLISHED);
        assertThat(readablePublished).isNotEmpty();
        Long postId = readablePublished.get(0);

        mockMvc.perform(get("/posts/{id}", postId)
                        .param("fromTriage", "1")
                        .param("status", "PUBLISHED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("reader-bookmark-btn")))
                .andExpect(content().string(not(containsString("reader-triage-bar"))))
                .andExpect(content().string(not(containsString("readerTopicsForm"))))
                .andExpect(content().string(not(containsString("readerTagsForm"))));

        mockMvc.perform(get("/posts/{id}", postId)
                        .with(user("admin").roles("ADMIN"))
                        .param("fromTriage", "1")
                        .param("status", "PUBLISHED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("reader-triage-bar")))
                .andExpect(content().string(containsString("readerTopicsForm")))
                .andExpect(content().string(containsString("readerTagsForm")));

        mockMvc.perform(post("/admin/triage/{id}/topics", postId)
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .header("X-Requested-With", "XMLHttpRequest")
                        .param("topicSlugs", "tarix", "edebiyyat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.topicItems.length()").value(2));

        mockMvc.perform(post("/admin/triage/{id}/tags", postId)
                        .with(user("admin").roles("ADMIN"))
                        .with(csrf())
                        .header("X-Requested-With", "XMLHttpRequest")
                        .param("tags", "bakı, tarix, Bakı,  arxiv "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.tags.length()").value(3))
                .andExpect(jsonPath("$.tags[0]").value("bakı"))
                .andExpect(jsonPath("$.tags[1]").value("tarix"))
                .andExpect(jsonPath("$.tags[2]").value("arxiv"));

        Post updated = postRepository.findById(postId).orElseThrow();
        assertThat(updated.getTagList()).containsExactly("bakı", "tarix", "arxiv");
    }

    @Test
    void savedPageAndBatchBookmarkApiPreserveOrderAndFilterToPublicPosts() throws Exception {
        mockMvc.perform(get("/saved"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Sonra oxu")))
                .andExpect(content().string(containsString("savedGrid")));

        List<Long> publicIds = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PUBLISHED);
        List<Long> pendingIds = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PENDING);
        assertThat(publicIds.size()).isGreaterThanOrEqualTo(2);
        assertThat(pendingIds).isNotEmpty();

        Long firstPub = publicIds.get(0);
        Long secondPub = publicIds.get(1);
        Long pending = pendingIds.get(0);

        String payload = "{\"ids\":[" + secondPub + "," + pending + "," + firstPub + "," + secondPub + "]}";
        mockMvc.perform(post("/api/posts/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(secondPub))
                .andExpect(jsonPath("$[1].id").value(firstPub));
    }
}

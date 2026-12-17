package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedFilter;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.PostTopic;
import com.azblog.azblog_backend.topic.PostTopicRepository;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicAssignmentSource;
import com.azblog.azblog_backend.topic.TopicRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class Sprint2IntegrationTest {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private TopicRepository topicRepository;

    @Autowired
    private PostTopicRepository postTopicRepository;

    @Autowired
    private AuthorRepository authorRepository;

    @Autowired
    private PostService postService;

    @Autowired
    private TopicService topicService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .apply(springSecurity())
                .build();
    }

    @Test
    void backfillPopulatedTopicsAndUnifiedAuthorsCleanly() {
        List<Topic> topics = topicRepository.findAllByOrderByDisplayOrderAsc();
        assertThat(topics).hasSize(13);

        long totalPosts = postRepository.count();
        assertThat(totalPosts).isGreaterThanOrEqualTo(340);
        assertThat(postTopicRepository.findAllAssignedPostIds().size()).isEqualTo(totalPosts);

        // briadmin must not be stored as a unified Author record
        assertThat(authorRepository.findBySlug("briadmin")).isEmpty();

        // Multi-domain canonical authors from authors.yaml exist
        assertThat(authorRepository.findBySlug("eli-novruzov")).isPresent();
        assertThat(authorRepository.findBySlug("ehmed-muxtar")).isPresent();
    }

    @Test
    void homepagePaginationAndCombinedFiltersWorkEndToEnd() throws Exception {
        FeedPage page1 = postService.getPublicFeedPage(new FeedFilter(null, null, null, null, null), 1);
        assertThat(page1.posts()).hasSize(PostService.DEFAULT_PAGE_SIZE);
        assertThat(page1.totalPages()).isGreaterThan(1);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Bütün mövzular")))
                .andExpect(content().string(containsString("Səhifə 1 / " + page1.totalPages())))
                .andExpect(content().string(containsString("/images/placeholders/")));

        mockMvc.perform(get("/").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Səhifə 2 / " + page1.totalPages())))
                .andExpect(content().string(containsString("← Əvvəlki")));

        // Diacritic-insensitive and fuzzy Azerbaijani keyword search
        FeedPage fuzzyLit = postService.getPublicFeedPage(
                new FeedFilter(null, null, null, null, "edebiyat"), 1);
        assertThat(fuzzyLit.totalCount()).isGreaterThan(0);

        mockMvc.perform(get("/")
                        .param("mode", "archive")
                        .param("topic", "edebiyyat")
                        .param("q", "seir"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Axtarış: “seir”")));
    }

    @Test
    void authorDirectoryAndUnifiedProfilesRenderPublicFieldsOnly() throws Exception {
        mockMvc.perform(get("/authors"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/authors/eli-novruzov")));

        mockMvc.perform(get("/authors/eli-novruzov"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Əli Novruzov")))
                .andExpect(content().string(containsString("Müəllif profili")))
                .andExpect(content().string(containsString("/images/placeholders/")));

        mockMvc.perform(get("/authors/ilkin-huseynli"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("İlkin Hüseynli")))
                .andExpect(content().string(containsString("/images/placeholders/")));

        mockMvc.perform(get("/images/placeholders/banner-image-1.jpeg"))
                .andExpect(status().isOk());

        Author muxtar = authorRepository.findBySlug("ehmed-muxtar").orElseThrow();
        MvcResult muxtarResult = mockMvc.perform(get("/authors/" + muxtar.getSlug()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("https://www.facebook.com/profile.php?id=100063503772932")))
                .andExpect(content().string(not(containsString("private_contact_info"))))
                .andExpect(content().string(not(containsString("NOT_CONTACTED"))))
                .andReturn();
        assertThat(muxtarResult.getResponse().getContentAsString()).contains("Facebook");
    }

    @Test
    void archivedReaderRendersTopicChipsAndAuthorProfileLinks() throws Exception {
        Post archivedPost = postService.getPublicFeedPage(
                        new FeedFilter(HostingMode.ARCHIVED_MIRROR, "eli-novruzov", null, null, null), 1, 1)
                .posts().get(0);

        mockMvc.perform(get("/posts/" + archivedPost.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/authors/eli-novruzov")))
                .andExpect(content().string(containsString("topic=")));
    }

    @Test
    void manualTriageTopicOverridePersistsAndSurvivesRuleReclassification() throws Exception {
        Post samplePost = postRepository.findAllByIdInWithBlog(
                        postRepository.findTriagePostIdsByStatus(CurationStatus.PUBLISHED, PageRequest.of(0, 1)))
                .get(0);
        List<PostTopic> originalAssignments = postTopicRepository.findByPostIdWithTopic(samplePost.getId());

        try {
            mockMvc.perform(post("/admin/triage/" + samplePost.getId() + "/topics")
                            .with(user("admin").roles("ADMIN"))
                            .with(csrf())
                            .param("topicSlugs", "felsefe", "tarix")
                            .param("returnStatus", "PUBLISHED"))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrlPattern("/admin/triage*"));

            List<PostTopic> updated = postTopicRepository.findByPostIdWithTopic(samplePost.getId());
            assertThat(updated).extracting(pt -> pt.getTopic().getSlug())
                    .containsExactlyInAnyOrder("felsefe", "tarix");
            assertThat(updated).allMatch(pt -> pt.getSource() == TopicAssignmentSource.MANUAL);

            // Re-running rule classification must NOT overwrite manual edits
            topicService.classifyAndSave(samplePost, true);
            List<PostTopic> afterReclassify = postTopicRepository.findByPostIdWithTopic(samplePost.getId());
            assertThat(afterReclassify).extracting(pt -> pt.getTopic().getSlug())
                    .containsExactlyInAnyOrder("felsefe", "tarix");
            assertThat(afterReclassify).allMatch(pt -> pt.getSource() == TopicAssignmentSource.MANUAL);
        } finally {
            // Restore original post_topics state so live database stays clean
            if (originalAssignments.stream().anyMatch(pt -> pt.getSource() == TopicAssignmentSource.MANUAL)) {
                List<String> origSlugs = originalAssignments.stream()
                        .map(pt -> pt.getTopic().getSlug())
                        .toList();
                topicService.updateManualTopics(samplePost.getId(), origSlugs);
            } else {
                topicService.resetToRuleClassification(samplePost.getId());
            }
        }
    }
}

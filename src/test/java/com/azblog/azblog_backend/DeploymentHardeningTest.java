package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedFilter;
import com.azblog.azblog_backend.post.PostCardView;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.security.SecurityProperties;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class DeploymentHardeningTest {

    @LocalServerPort
    private int port;

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private PostService postService;

    @Autowired
    private SecurityProperties securityProperties;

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

        fixtures.createPost(
                eliBlog,
                eli,
                eli.getDisplayName(),
                CurationStatus.PUBLISHED,
                "Arxivlənmiş ədəbiyyat yazısı",
                "Meta teq testi üçün arxiv yazısı.",
                "Ədəbiyyat və tənqid mətni.",
                OffsetDateTime.parse("2014-02-15T12:00:00Z"),
                "# Arxivlənmiş ədəbiyyat yazısı\n\nOxuna bilən məqalə.",
                true
        );
        fixtures.createPost(
                eliBlog,
                eli,
                eli.getDisplayName(),
                CurationStatus.PENDING,
                "Gözləyən triage yazısı",
                "Admin yoxlaması gözləyir.",
                "Gözləyən məqalə mətni.",
                OffsetDateTime.parse("2014-02-16T12:00:00Z"),
                "# Gözləyən triage yazısı\n\nGözləmədə olan mətn.",
                true
        );
    }

    @Test
    void adminRoutesRequireAuthenticationAndCsrf() throws Exception {
        mockMvc.perform(get("/admin/triage"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/login"));

        List<Long> pending = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PENDING);
        assertThat(pending).isNotEmpty();
        Long pendingId = pending.get(0);

        mockMvc.perform(post("/admin/triage/{id}/publish", pendingId)
                        .with(csrf())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/admin/triage/{id}/publish", pendingId)
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/admin/triage/{id}/publish", pendingId)
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
    }

    @Test
    void formLoginAndHttpBasicAuthenticateAdmin() throws Exception {
        String adminUser = securityProperties.adminUsername();
        String adminPass = securityProperties.adminPassword();

        mockMvc.perform(post("/admin/login")
                        .with(csrf())
                        .param("username", adminUser)
                        .param("password", "wrong-password"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/login?error"));

        mockMvc.perform(post("/admin/login")
                        .with(csrf())
                        .param("username", adminUser)
                        .param("password", adminPass))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/triage"));

        mockMvc.perform(get("/admin/triage")
                        .with(httpBasic(adminUser, adminPass)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/admin/triage")
                        .with(httpBasic(adminUser, "wrong-password")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pendingPostsAndAdminControlsAreGatedBehindRoleAdmin() throws Exception {
        List<Long> pending = postRepository.findReadableTriagePostIdsByStatus(CurationStatus.PENDING);
        assertThat(pending).isNotEmpty();
        Long pendingId = pending.get(0);

        mockMvc.perform(get("/posts/{id}", pendingId))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/posts/{id}", pendingId).param("fromTriage", "1"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/posts/{id}", pendingId)
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("reader-triage-bar")));

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("class=\"triage-link\""))));

        mockMvc.perform(get("/").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"triage-link")));
    }

    @Test
    void actuatorOnlyExposesHealthAndStrongPasswordValidationWorks() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"status\":\"UP\"")));

        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/login"));
        mockMvc.perform(get("/actuator/env").with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/beans").with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());

        SecurityProperties badDefault = new SecurityProperties("admin", "azblog-dev-change-me", true);
        assertThatThrownBy(badDefault::validate).isInstanceOf(IllegalStateException.class);

        SecurityProperties badShort = new SecurityProperties("admin", "short", true);
        assertThatThrownBy(badShort::validate).isInstanceOf(IllegalStateException.class);

        new SecurityProperties("admin", "correct-horse-battery-staple-42", true).validate();

        new SecurityProperties("admin", "$2a$10$7EqJtq98hPqEX7fNZaFWoOHiH1wX9f2V1hE9T8a9eP1wO5Y8v8lW.", true).validate();
    }

    @Test
    void securityHeadersArePresentOnResponses() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("form-action 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString(
                        "frame-src https://www.youtube-nocookie.com https://player.vimeo.com https://www.dailymotion.com "
                                + "https://w.soundcloud.com https://open.spotify.com https://bandcamp.com https://player-widget.mixcloud.com")))
                .andExpect(header().string("Content-Security-Policy", containsString("object-src 'none'")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("'unsafe-inline'"))));
    }

    @Test
    void openGraphTwitterAndRobotsMetaTagsRenderProperly() throws Exception {
        PostCardView archivedPost = postService.getPublicFeedPage(
                        new FeedFilter(HostingMode.ARCHIVED_MIRROR, "eli-novruzov", null, null, null), 1, 1)
                .posts().get(0);

        HttpClient client = HttpClient.newHttpClient();

        HttpResponse<String> postResp = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/posts/" + archivedPost.id()))
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "azblog.az")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(postResp.statusCode()).isEqualTo(200);
        assertThat(postResp.body())
                .contains("<link rel=\"canonical\"")
                .contains("href=\"https://azblog.az/posts/" + archivedPost.id() + "\"")
                .contains("<meta property=\"og:type\"")
                .contains("content=\"article\"")
                .contains("<meta property=\"og:site_name\" content=\"azblog\">")
                .contains("<meta property=\"og:url\"")
                .contains("content=\"https://azblog.az/posts/" + archivedPost.id() + "\"")
                .contains("<meta property=\"og:image\"")
                .contains("content=\"https://azblog.az/")
                .contains("<meta property=\"article:author\"")
                .contains("<meta name=\"twitter:card\"")
                .contains("content=\"summary_large_image\"")
                .contains("<meta name=\"twitter:image\"");

        HttpResponse<String> authorResp = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/authors/eli-novruzov"))
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "azblog.az")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(authorResp.statusCode()).isEqualTo(200);
        assertThat(authorResp.body())
                .contains("<meta property=\"og:type\"")
                .contains("content=\"profile\"")
                .contains("<meta property=\"og:url\"")
                .contains("content=\"https://azblog.az/authors/eli-novruzov\"")
                .contains("<meta name=\"twitter:card\"");

        HttpResponse<String> feedResp = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/"))
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "azblog.az")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(feedResp.statusCode()).isEqualTo(200);
        assertThat(feedResp.body())
                .contains("<meta property=\"og:type\"")
                .contains("content=\"website\"")
                .contains("<meta property=\"og:url\"")
                .contains("content=\"https://azblog.az/\"")
                .contains("<meta property=\"og:image\"")
                .contains("content=\"https://azblog.az/");

        mockMvc.perform(get("/admin/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<meta name=\"robots\"")))
                .andExpect(content().string(containsString("content=\"noindex, nofollow\"")));
    }

    @Test
    void customErrorPagesRenderWithoutStackTraces() throws Exception {
        HttpClient client = HttpClient.newHttpClient();

        HttpResponse<String> missingPostHtml = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/posts/999999999"))
                        .header("Accept", MediaType.TEXT_HTML_VALUE)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(missingPostHtml.statusCode()).isEqualTo(404);
        assertThat(missingPostHtml.body())
                .contains("Səhifə tapılmadı")
                .contains("noindex, nofollow")
                .doesNotContain("Whitelabel Error Page")
                .doesNotContain("ResponseStatusException");

        HttpResponse<String> missingRouteHtml = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/non-existent-editorial-page"))
                        .header("Accept", MediaType.TEXT_HTML_VALUE)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(missingRouteHtml.statusCode()).isEqualTo(404);
        assertThat(missingRouteHtml.body())
                .contains("Səhifə tapılmadı")
                .doesNotContain("Whitelabel Error Page");

        HttpResponse<String> missingRouteJson = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/non-existent-editorial-page"))
                        .header("Accept", MediaType.APPLICATION_JSON_VALUE)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(missingRouteJson.statusCode()).isEqualTo(404);
        assertThat(missingRouteJson.body())
                .contains("\"status\":404")
                .doesNotContain("\"trace\"");

        mockMvc.perform(get("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(containsString("Texniki xəta baş verdi")))
                .andExpect(content().string(containsString("noindex, nofollow")))
                .andExpect(content().string(not(containsString("Exception"))));
    }
}

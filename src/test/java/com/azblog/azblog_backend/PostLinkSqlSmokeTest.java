package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.link.ExternalLinkCheckService;
import com.azblog.azblog_backend.link.PostLinkRepository;
import com.azblog.azblog_backend.link.PostLinkService;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Smoke test: every post_links SQL statement executes against the real schema. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class PostLinkSqlSmokeTest {

    @Autowired
    PostLinkService service;
    @Autowired
    PostLinkRepository repository;
    @Autowired
    ExternalLinkCheckService checker;
    @Autowired
    IntegrationTestFixtures fixtures;

    private Long sourcePostId;
    private Long targetPostId;

    @BeforeEach
    void setUp() {
        fixtures.resetContentTables();
        Blog eliBlog = fixtures.requireBlog("eli-novruzov");
        Blog rasionalBlog = fixtures.requireBlog("rasional");
        Author eli = fixtures.requireAuthor("eli-novruzov");

        Post targetPost = fixtures.createPost(
                eliBlog,
                eli,
                eli.getDisplayName(),
                CurationStatus.PUBLISHED,
                "Hədəf məqalə",
                "Qısa təsvir.",
                "Hədəf məqalənin mətni.",
                OffsetDateTime.parse("2014-03-01T10:00:00Z"),
                "# Hədəf məqalə\n\nTam mətn.",
                true
        );
        String markdown = """
                # Mənbə məqalə

                [Daxili yazı](%s)
                [Daxili bloq](%s)
                [Xarici keçid](https://external-smoke.example/article)
                """.formatted(targetPost.getCanonicalUrl(), rasionalBlog.getBaseUrl());

        Post sourcePost = fixtures.createPost(
                eliBlog,
                eli,
                eli.getDisplayName(),
                CurationStatus.PUBLISHED,
                "Mənbə məqalə",
                "Mənbə təsvir.",
                "Mənbə məqalənin mətni.",
                OffsetDateTime.parse("2014-04-01T10:00:00Z"),
                markdown,
                true
        );
        this.sourcePostId = sourcePost.getId();
        this.targetPostId = targetPost.getId();
    }

    @Test
    void statementsExecute() {
        PostLinkService.ResolveSummary summary = service.resolveAll();
        assertNotNull(summary);
        assertThat(summary.posts()).isEqualTo(2);
        assertThat(summary.links()).isGreaterThanOrEqualTo(3);
        assertThat(summary.internal()).isGreaterThanOrEqualTo(2);

        assertThat(repository.findLinkViews(sourcePostId)).hasSizeGreaterThanOrEqualTo(3);
        assertThat(repository.findBacklinks(targetPostId, 10)).isNotEmpty();
        assertThat(repository.findPendingExternal(5, Instant.now().minusSeconds(60))).isNotEmpty();
        assertNotNull(service.rewriterFor(sourcePostId));
    }
}

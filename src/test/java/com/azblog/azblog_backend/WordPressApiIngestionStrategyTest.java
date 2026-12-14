package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.ingestion.RawPost;
import com.azblog.azblog_backend.ingestion.WordPressApiIngestionStrategy;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WordPressApiIngestionStrategyTest {

    @Test
    void parsesWordPressRestItemWithYoastAuthorFeaturedMediaAndExcludesEnglishPath() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        IngestionProperties props = new IngestionProperties();
        WordPressApiIngestionStrategy strategy = new WordPressApiIngestionStrategy(
                new IngestionHttpClient(props), new ContentExtractor(), props, mapper);

        Blog blog = new Blog();
        blog.setName("Baku Research Institute");
        blog.setBaseUrl("https://bakuresearchinstitute.org/");
        blog.setIngestMethod(IngestMethod.WORDPRESS_API);
        blog.setHostingMode(HostingMode.EXTERNAL_LINK);

        String azJson = """
                {
                  "link": "https://bakuresearchinstitute.org/hicab-qadagasi/",
                  "date_gmt": "2026-12-08T10:25:47",
                  "title": { "rendered": "Hicab qadağası: &#8220;dünyəvilik&#8221; və dövlət" },
                  "content": { "rendered": "<p>Azərbaycanda dünyəvilik və ictimai debatlar haqqında ətraflı araşdırma.</p>" },
                  "excerpt": { "rendered": "<p>Qısa məzmun</p>" },
                  "yoast_head_json": {
                    "author": "Shalala Mammadova Şəlalə Məmmədova",
                    "og_image": [{ "url": "https://bakuresearchinstitute.org/wp-content/uploads/2026/12/cover.png" }]
                  },
                  "_embedded": {
                    "author": [{ "code": "rest_user_invalid_id" }],
                    "wp:featuredmedia": [{ "source_url": "https://bakuresearchinstitute.org/wp-content/uploads/2026/12/cover.png" }],
                    "wp:term": [[{ "name": "TƏRCÜMƏ" }]]
                  }
                }
                """;

        JsonNode azNode = mapper.readTree(azJson);
        RawPost post = strategy.parsePost(azNode, blog, List.of("/en/"), Set.of(), new HashSet<>());

        assertThat(post).isNotNull();
        assertThat(post.title()).isEqualTo("Hicab qadağası: “dünyəvilik” və dövlət");
        assertThat(post.author()).isEqualTo("Şəlalə Məmmədova");
        assertThat(post.coverImageUrl()).isEqualTo("https://bakuresearchinstitute.org/wp-content/uploads/2026/12/cover.png");
        assertThat(post.tags()).containsExactly("TƏRCÜMƏ");
        assertThat(post.publishedAt().getYear()).isEqualTo(2026);

        String enJson = """
                {
                  "link": "https://bakuresearchinstitute.org/en/some-english-post/",
                  "title": { "rendered": "English Post" },
                  "content": { "rendered": "<p>English body</p>" }
                }
                """;
        RawPost excluded = strategy.parsePost(mapper.readTree(enJson), blog, List.of("/en/"), Set.of(), new HashSet<>());
        assertThat(excluded).isNull();
    }
}

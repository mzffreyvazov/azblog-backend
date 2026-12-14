package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.ingestion.RawPost;
import com.azblog.azblog_backend.ingestion.WordPressComApiIngestionStrategy;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class WordPressComApiIngestionStrategyTest {

    @Test
    void parsesWordPressComRestItemWithFeaturedImageTagsAndMarkdown() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        IngestionProperties props = new IngestionProperties();
        WordPressComApiIngestionStrategy strategy = new WordPressComApiIngestionStrategy(
                new IngestionHttpClient(props), new ContentExtractor(), props, mapper);

        Blog blog = new Blog();
        blog.setName("Araz Yusubov");
        blog.setBaseUrl("https://arazyusubov.wordpress.com/");
        blog.setIngestMethod(IngestMethod.WORDPRESS_COM_API);
        blog.setHostingMode(HostingMode.EXTERNAL_LINK);

        String wpComJson = """
                {
                  "URL": "https://arazyusubov.wordpress.com/2013/09/18/dil-ve-texnologiya/",
                  "date": "2013-09-18T14:20:00+04:00",
                  "title": "Dil və &#8220;texnologiya&#8221;",
                  "content": "<p>Azərbaycan dilinin rəqəmsal mühitdə inkişafı haqqında düşüncələr.</p><p><img src=\\"https://arazyusubov.files.wordpress.com/2013/09/keyboard.png\\" alt=\\"Klaviatura\\"/></p>",
                  "excerpt": "<p>Qısa xülasə</p>",
                  "featured_image": "https://arazyusubov.files.wordpress.com/2013/09/cover.jpg",
                  "author": { "name": "Araz Yusubov" },
                  "categories": {
                    "Uncategorized": { "name": "Uncategorized" },
                    "Texnologiya": { "name": "Texnologiya" }
                  },
                  "tags": {
                    "Dil": { "name": "Dil" }
                  }
                }
                """;

        JsonNode node = mapper.readTree(wpComJson);
        RawPost post = strategy.parsePost(node, blog, List.of(), Set.of(), new HashSet<>());

        assertThat(post).isNotNull();
        assertThat(post.title()).isEqualTo("Dil və “texnologiya”");
        assertThat(post.author()).isEqualTo("Araz Yusubov");
        assertThat(post.coverImageUrl()).isEqualTo("https://arazyusubov.files.wordpress.com/2013/09/cover.jpg");
        assertThat(post.bodyMarkdown()).contains("https://arazyusubov.files.wordpress.com/2013/09/keyboard.png");
        assertThat(post.tags()).containsExactly("Texnologiya", "Dil");
        assertThat(post.publishedAt().getYear()).isEqualTo(2013);
    }
}

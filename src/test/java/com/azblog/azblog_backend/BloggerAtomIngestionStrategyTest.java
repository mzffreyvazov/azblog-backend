package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.blog.IngestMethod;
import com.azblog.azblog_backend.ingestion.BloggerAtomIngestionStrategy;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.ingestion.RawPost;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BloggerAtomIngestionStrategyTest {

    @Test
    void parsesBloggerJsonEntryWithAzerbaijaniUtf8ImagesTagsAndMarkdown() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        IngestionProperties props = new IngestionProperties();
        BloggerAtomIngestionStrategy strategy = new BloggerAtomIngestionStrategy(
                new IngestionHttpClient(props), new ContentExtractor(), props, mapper);

        Blog blog = new Blog();
        blog.setName("İlkin Hacıyev");
        blog.setAuthor("İlkin Hacıyev");
        blog.setBaseUrl("https://ilkinhajiyev.blogspot.com/");
        blog.setIngestMethod(IngestMethod.BLOGGER_ATOM);
        blog.setHostingMode(HostingMode.EXTERNAL_LINK);

        String entryJson = """
                {
                  "published": { "$t": "2011-04-12T10:15:00.000+04:00" },
                  "title": { "$t": "Bakı &amp; Xəzər qeydləri" },
                  "content": { "$t": "<p>Azərbaycan bloqçuluğunda əhəmiyyətli mövzular.</p><p><img src=\\"https://1.bp.blogspot.com/photo/baku.jpg\\" alt=\\"Bakı\\"/></p>" },
                  "link": [
                    { "rel": "self", "href": "https://ilkinhajiyev.blogspot.com/feeds/posts/default/123" },
                    { "rel": "alternate", "href": "http://ilkinhajiyev.blogspot.az/2011/04/baki-xezer.html" }
                  ],
                  "author": [{ "name": { "$t": "Unknown" } }],
                  "category": [{ "term": "Cəmiyyət" }, { "term": "Tarix" }],
                  "media$thumbnail": { "url": "https://1.bp.blogspot.com/s72-c/thumb.jpg" }
                }
                """;

        JsonNode node = mapper.readTree(entryJson);
        RawPost post = strategy.parseEntry(node, blog, List.of("/search/"), Set.of(), new HashSet<>());

        assertThat(post).isNotNull();
        assertThat(post.title()).isEqualTo("Bakı & Xəzər qeydləri");
        assertThat(post.canonicalUrl()).isEqualTo("https://ilkinhajiyev.blogspot.com/2011/04/baki-xezer.html");
        assertThat(post.author()).isEqualTo("İlkin Hacıyev");
        assertThat(post.coverImageUrl()).isEqualTo("https://1.bp.blogspot.com/photo/baku.jpg");
        assertThat(post.bodyMarkdown()).contains("https://1.bp.blogspot.com/photo/baku.jpg");
        assertThat(post.tags()).containsExactly("Cəmiyyət", "Tarix");
        assertThat(post.publishedAt().getYear()).isEqualTo(2011);

        String thumbOnlyJson = """
                {
                  "published": { "$t": "2012-01-05T10:15:00.000Z" },
                  "title": { "$t": "Yalnız kiçik şəkil" },
                  "content": { "$t": "<p>Mətn burada.</p>" },
                  "link": [{ "rel": "alternate", "href": "https://ilkinhajiyev.blogspot.com/2012/01/thumb.html" }],
                  "media$thumbnail": { "url": "https://1.bp.blogspot.com/s72-c/thumb.jpg" }
                }
                """;
        RawPost thumbPost = strategy.parseEntry(mapper.readTree(thumbOnlyJson), blog, List.of(), Set.of(), new HashSet<>());
        assertThat(thumbPost).isNotNull();
        assertThat(thumbPost.coverImageUrl()).isEqualTo("https://1.bp.blogspot.com/s1200/thumb.jpg");
    }
}

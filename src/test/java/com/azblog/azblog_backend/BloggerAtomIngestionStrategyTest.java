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

    @Test
    void summaryOnlyShortPostPrefersFullArticleHtmlWithEmbeddedImagesEvenWhenWordCountMatches() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        IngestionProperties props = new IngestionProperties();
        String fullPageHtml = """
                <html lang="az">
                <body>
                <div id="Blog1">
                  <div class="post-body entry-content">
                    <div class="separator">
                      <a href="https://blogger.googleusercontent.com/img/b/smiles/s1600/smiles.jpg">
                        <img src="https://blogger.googleusercontent.com/img/b/smiles/s320/smiles.jpg" width="320" height="162" />
                      </a>
                    </div>
                    <p>İstifadə etmək üçün yeni smayllar təklif edirəm. Təbii ki, əgər indiyədək istifadə olunmayıbsa.</p>
                  </div>
                </div>
                </body>
                </html>
                """;
        IngestionHttpClient stubClient = new IngestionHttpClient(props) {
            @Override
            public String fetchUtf8(String url) {
                return fullPageHtml;
            }
        };
        BloggerAtomIngestionStrategy strategy = new BloggerAtomIngestionStrategy(
                stubClient, new ContentExtractor(), props, mapper);

        Blog blog = new Blog();
        blog.setName("Firudin Allahverdi");
        blog.setAuthor("Firudin Allahverdi");
        blog.setBaseUrl("https://fallahverdi.blogspot.com/");
        blog.setIngestMethod(IngestMethod.BLOGGER_ATOM);
        blog.setHostingMode(HostingMode.EXTERNAL_LINK);

        String summaryOnlyEntryJson = """
                {
                  "published": { "$t": "2012-01-08T22:46:00.003Z" },
                  "title": { "$t": "Smayllar &lt;\\\\" },
                  "summary": { "$t": "İstifadə etmək üçün yeni smayllar təklif edirəm. Təbii ki, əgər indiyədək istifadə olunmayıbsa." },
                  "link": [{ "rel": "alternate", "href": "https://fallahverdi.blogspot.com/2012/01/smayllar.html" }],
                  "media$thumbnail": { "url": "https://blogger.googleusercontent.com/img/b/smiles/s72-c/smiles.jpg" }
                }
                """;

        RawPost post = strategy.parseEntry(mapper.readTree(summaryOnlyEntryJson), blog, List.of(), Set.of(), new HashSet<>());
        assertThat(post).isNotNull();
        assertThat(post.wordCount()).isEqualTo(13);
        assertThat(post.bodyMarkdown()).contains("https://blogger.googleusercontent.com/img/b/smiles/s320/smiles.jpg");
        assertThat(post.bodyMarkdown()).contains("İstifadə etmək üçün yeni smayllar təklif edirəm.");
    }

    @Test
    void paginatesPastResponseSizeCappedPagesUsingOpenSearchTotalResults() {
        ObjectMapper mapper = new ObjectMapper();
        IngestionProperties props = new IngestionProperties();
        String page1 = """
                {
                  "feed": {
                    "openSearch$totalResults": { "$t": "4" },
                    "entry": [
                      {
                        "published": { "$t": "2014-01-04T10:00:00.000Z" },
                        "title": { "$t": "Yazı 1" },
                        "content": { "$t": "<p>Birinci məqalənin mətni.</p>" },
                        "link": [{ "rel": "alternate", "href": "https://zaurqurban.blogspot.com/2014/01/yazi-1.html" }]
                      },
                      {
                        "published": { "$t": "2014-01-03T10:00:00.000Z" },
                        "title": { "$t": "Yazı 2" },
                        "content": { "$t": "<p>İkinci məqalənin mətni.</p>" },
                        "link": [{ "rel": "alternate", "href": "https://zaurqurban.blogspot.com/2014/01/yazi-2.html" }]
                      }
                    ]
                  }
                }
                """;
        String page2 = """
                {
                  "feed": {
                    "openSearch$totalResults": { "$t": "4" },
                    "entry": [
                      {
                        "published": { "$t": "2014-01-02T10:00:00.000Z" },
                        "title": { "$t": "Yazı 3" },
                        "content": { "$t": "<p>Üçüncü məqalənin mətni.</p>" },
                        "link": [{ "rel": "alternate", "href": "https://zaurqurban.blogspot.com/2014/01/yazi-3.html" }]
                      },
                      {
                        "published": { "$t": "2014-01-01T10:00:00.000Z" },
                        "title": { "$t": "Yazı 4" },
                        "content": { "$t": "<p>Dördüncü məqalənin mətni.</p>" },
                        "link": [{ "rel": "alternate", "href": "https://zaurqurban.blogspot.com/2014/01/yazi-4.html" }]
                      }
                    ]
                  }
                }
                """;
        IngestionHttpClient stubClient = new IngestionHttpClient(props) {
            @Override
            public String fetchUtf8(String url) {
                if (url.contains("start-index=1")) {
                    return page1;
                }
                if (url.contains("start-index=3")) {
                    return page2;
                }
                throw new IllegalArgumentException("Unexpected URL: " + url);
            }
        };

        BloggerAtomIngestionStrategy strategy = new BloggerAtomIngestionStrategy(
                stubClient, new ContentExtractor(), props, mapper);

        Blog blog = new Blog();
        blog.setName("Zaur Qurban");
        blog.setAuthor("Zaur Qurban");
        blog.setBaseUrl("https://zaurqurban.blogspot.com/");
        blog.setIngestMethod(IngestMethod.BLOGGER_ATOM);
        blog.setHostingMode(HostingMode.EXTERNAL_LINK);

        List<RawPost> collected = new java.util.ArrayList<>();
        int count = strategy.fetchAndConsume(blog, Set.of(), 0, collected::add);

        assertThat(count).isEqualTo(4);
        assertThat(collected).extracting(RawPost::title)
                .containsExactly("Yazı 1", "Yazı 2", "Yazı 3", "Yazı 4");
    }
}

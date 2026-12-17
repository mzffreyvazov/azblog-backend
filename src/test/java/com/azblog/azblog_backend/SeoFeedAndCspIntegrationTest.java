package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.triage.TriageService;
import com.azblog.azblog_backend.web.PlaceholderBannerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class SeoFeedAndCspIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private IntegrationTestFixtures fixtures;

    @Autowired
    private TriageService triageService;

    @Autowired
    private PlaceholderBannerService placeholderBannerService;

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private Post mirroredPublished;
    private Post externalPublished;
    private Post mirroredPending;

    @BeforeEach
    void setUp() {
        fixtures.resetContentTables();

        Blog archivedBlog = fixtures.requireBlog("eli-novruzov");
        Author eli = fixtures.requireAuthor("eli-novruzov");

        Blog activeBlog = fixtures.requireBlog("baku-research-institute");
        Author ilkin = fixtures.requireAuthor("ilkin-huseynli");

        mirroredPublished = fixtures.createPost(
                archivedBlog,
                eli,
                eli.getDisplayName(),
                CurationStatus.PUBLISHED,
                "Arxiv güzgüsü <Ədəbiyyat & Tarix>",
                "Arxiv yazısı qısa məzmunu.",
                "Arxiv yazısı tam mətni.",
                OffsetDateTime.parse("2014-03-10T12:00:00Z"),
                "# Arxiv yazısı\n\nTam mətn.",
                true
        );

        externalPublished = fixtures.createPost(
                activeBlog,
                ilkin,
                ilkin.getDisplayName(),
                CurationStatus.FEATURED,
                "Aktiv bloq müasir esse",
                "Müasir esse qısa məzmunu.",
                "Müasir esse tam mətni.",
                OffsetDateTime.parse("2025-05-01T10:00:00Z"),
                null,
                true
        );

        mirroredPending = fixtures.createPost(
                archivedBlog,
                eli,
                eli.getDisplayName(),
                CurationStatus.PENDING,
                "Yoxlanılmamış gözləyən yazı",
                "Gözləmədə olan məzmun.",
                "Gözləyən mətn.",
                OffsetDateTime.parse("2014-04-01T12:00:00Z"),
                "# Gözləyən yazı\n\nMətn.",
                false
        );
    }

    @Test
    void sitemapXmlIncludesMirroredPostsAndAuthorsAndEvictsOnTriagePublish() throws Exception {
        HttpResponse<String> firstResp = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/sitemap.xml"))
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "azblog.az")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );

        assertThat(firstResp.statusCode()).isEqualTo(200);
        assertThat(firstResp.headers().firstValue("Content-Type")).contains("application/xml;charset=UTF-8");
        assertThat(firstResp.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("max-age=600"));

        String sitemap = firstResp.body();
        assertThat(sitemap)
                .contains("<loc>https://azblog.az/</loc>")
                .contains("<loc>https://azblog.az/authors</loc>")
                .contains("<loc>https://azblog.az/authors/eli-novruzov</loc>")
                .contains("<loc>https://azblog.az/authors/ilkin-huseynli</loc>")
                .contains("<loc>https://azblog.az/posts/" + mirroredPublished.getId() + "</loc>")
                .contains("<lastmod>")
                .doesNotContain("/posts/" + externalPublished.getId())
                .doesNotContain("/posts/" + mirroredPending.getId());

        Document doc = parseXml(sitemap);
        assertThat(doc.getDocumentElement().getLocalName()).isEqualTo("urlset");

        // Publishing the pending post should evict sitemap cache immediately
        triageService.updateStatus(mirroredPending.getId(), CurationStatus.PUBLISHED, null);

        HttpResponse<String> updatedResp = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/sitemap.xml"))
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "azblog.az")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );

        assertThat(updatedResp.statusCode()).isEqualTo(200);
        assertThat(updatedResp.body())
                .contains("<loc>https://azblog.az/posts/" + mirroredPending.getId() + "</loc>");
    }

    @Test
    void feedXmlReturnsValidRss20OfRecentPublicPostsOnly() throws Exception {
        HttpResponse<String> resp = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/feed.xml"))
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "azblog.az")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );

        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.headers().firstValue("Content-Type")).contains("application/rss+xml;charset=UTF-8");
        assertThat(resp.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("max-age=600"));

        String rss = resp.body();
        assertThat(rss)
                .contains("<atom:link href=\"https://azblog.az/feed.xml\"")
                .contains("<title>Arxiv güzgüsü &lt;Ədəbiyyat &amp; Tarix&gt;</title>")
                .contains("<link>https://azblog.az/posts/" + mirroredPublished.getId() + "</link>")
                .contains("<link>" + externalPublished.getCanonicalUrl() + "</link>")
                .contains("<dc:creator>")
                .contains("<pubDate>")
                .contains("<category>")
                .doesNotContain("Yoxlanılmamış gözləyən yazı");

        Document doc = parseXml(rss);
        assertThat(doc.getDocumentElement().getNodeName()).isEqualTo("rss");
    }

    @Test
    void renamedPlaceholderBannerIsDiscoveredAndServed() throws Exception {
        assertThat(placeholderBannerService.getPlaceholderUrls())
                .anyMatch(url -> url.contains("banner-image-5.jpeg"))
                .noneMatch(url -> url.contains("banner-iamge-5.jpeg"));

        HttpResponse<byte[]> resp = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/images/placeholders/banner-image-5.jpeg"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray()
        );
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).isNotEmpty();
    }

    private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}

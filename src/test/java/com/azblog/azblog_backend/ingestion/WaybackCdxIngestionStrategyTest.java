package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.ExtractionConfig;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.blog.IngestMethod;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WaybackCdxIngestionStrategyTest {

    private static final String DYNAMIC_VIEWS_HTML = """
            <!DOCTYPE HTML>
            <html class='v2' dir='ltr'>
            <head>
            <meta content='blogger' name='generator'/>
            <meta content='İran səfiri Möhsün Pak Ayinin Stenli Eskuderoya dönməsi' property='og:title'/>
            <meta content='Möhsün Pak Ayini İran İslam Respublikasının bəlkə də dünayda ən zəif, iş bacarmaz kadrıdır. İranın öz işidir, yəqin onlara beləsi sərf e...' property='og:description'/>
            <meta content='dynamic' name='blogger-template'/>
            <title>Nə etməli?: İran səfiri</title>
            </head>
            <body class='variant-timeslide'>
            <div class='main section' id='main'></div>
            <script>window.onload = function() { blogger.ui().configure().view(); };</script>
            </body>
            </html>
            """;

    private static final String CLASSIC_BLOGGER_HTML = """
            <!DOCTYPE html>
            <html>
            <head>
            <title>Nə etməli?: Bir məhkəmənin həsrətindəyəm</title>
            </head>
            <body>
            <div id='Blog1'>
              <h3 class='post-title entry-title'>Bir məhkəmənin həsrətindəyəm</h3>
              <div class='post-body entry-content' id='post-body-8208289561840125877'>
                <p>Dünən siyasi məhbusların məhkəməsində idim. Bu gün də oldum. Sabah da olacağam.
                İndi mən də düşünürəm ki, insanları ədalətsizcə yoran bu məhkəmələrə son qoymaq lazımdır.</p>
              </div>
            </div>
            </body>
            </html>
            """;

    private IngestionHttpClient httpClient;
    private WaybackCdxIngestionStrategy strategy;
    private Blog blog;

    @BeforeEach
    void setUp() {
        httpClient = mock(IngestionHttpClient.class);
        ContentExtractor contentExtractor = new ContentExtractor();
        IngestionProperties properties = new IngestionProperties();
        properties.setWaybackDelayMs(0);
        strategy = new WaybackCdxIngestionStrategy(httpClient, contentExtractor, properties, new ObjectMapper());

        blog = new Blog();
        blog.setName("Natiq Ədilov (Blogspot)");
        blog.setAuthor("Natiq Ədilov");
        blog.setBaseUrl("http://natig-adilov.blogspot.com/");
        blog.setIngestMethod(IngestMethod.WAYBACK_CDX);
        blog.setHostingMode(HostingMode.ARCHIVED_MIRROR);
        ExtractionConfig config = new ExtractionConfig();
        config.setContentSelector("#Blog1 .post-body, .post-body[id^='post-body-'], div.post-body");
        blog.setExtractionConfig(config);
    }

    @Test
    void skipsBloggerDynamicViewsShellInsteadOfSavingTruncatedOgDescription() {
        var candidate = new WaybackCdxIngestionStrategy.CdxCandidate(
                "20161013171844",
                "http://natig-adilov.blogspot.com:80/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html",
                "http://natig-adilov.blogspot.com/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html"
        );

        RawPost post = strategy.extractSnapshot(
                blog,
                candidate,
                "https://web.archive.org/web/20161013171844/http://natig-adilov.blogspot.com:80/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html",
                DYNAMIC_VIEWS_HTML
        );

        assertThat(post).isNull();
    }

    @Test
    void extractsFullArticleFromClassicBloggerSnapshot() {
        var candidate = new WaybackCdxIngestionStrategy.CdxCandidate(
                "20111027145237",
                "http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html",
                "http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"
        );

        RawPost post = strategy.extractSnapshot(
                blog,
                candidate,
                "https://web.archive.org/web/20111027145237/http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html",
                CLASSIC_BLOGGER_HTML
        );

        assertThat(post).isNotNull();
        assertThat(post.title()).isEqualTo("Bir məhkəmənin həsrətindəyəm");
        assertThat(post.rawText()).contains("siyasi məhbusların məhkəməsində idim");
    }

    @Test
    void skipsNonBloggerEmptyPageWithTruncatedEllipsisMetaDescription() {
        String emptyJsPage = """
                <!DOCTYPE html>
                <html>
                <head>
                  <title>Some JS Page</title>
                  <meta property='og:title' content='Some JS Page'/>
                  <meta property='og:description' content='Bu yazı yalnız JavaScript ilə yüklənir və burada yarımçıq kəsilir...'/>
                </head>
                <body><div id='app'></div></body>
                </html>
                """;
        var candidate = new WaybackCdxIngestionStrategy.CdxCandidate(
                "20180101000000",
                "http://example.com/2018/01/some-post.html",
                "http://example.com/2018/01/some-post.html"
        );
        Blog genericBlog = new Blog();
        genericBlog.setName("Example");
        genericBlog.setBaseUrl("http://example.com/");

        assertThat(strategy.extractSnapshot(genericBlog, candidate, "https://web.archive.org/web/20180101000000/http://example.com/2018/01/some-post.html", emptyJsPage))
                .isNull();
    }

    @Test
    void allowsOgDescriptionFallbackForVideoPagesWithIframeEmbed() {
        String videoPage = """
                <!DOCTYPE html>
                <html>
                <head>
                  <title>Video Müsahibə | Rasional</title>
                  <meta property='og:title' content='Video Müsahibə'/>
                  <meta property='og:description' content='Bu videoda iqtisadi islahatlar və regional əməkdaşlıq müzakirə olunur.'/>
                </head>
                <body>
                  <article>
                    <h1 class='entry-title'>Video Müsahibə</h1>
                    <div class='entry-content'>
                      <iframe src='https://www.youtube.com/embed/dQw4w9WgXcQ'></iframe>
                    </div>
                  </article>
                </body>
                </html>
                """;
        var candidate = new WaybackCdxIngestionStrategy.CdxCandidate(
                "20210101000000",
                "https://rasional.org/videos/video-musahibe/",
                "https://rasional.org/videos/video-musahibe/"
        );
        Blog rasional = new Blog();
        rasional.setName("Rasional");
        rasional.setBaseUrl("https://rasional.org/");

        RawPost post = strategy.extractSnapshot(rasional, candidate, "https://web.archive.org/web/20210101000000/https://rasional.org/videos/video-musahibe/", videoPage);

        assertThat(post).isNotNull();
        assertThat(post.title()).isEqualTo("Video Müsahibə");
        assertThat(post.rawText()).contains("iqtisadi islahatlar");
    }

    @Test
    void selectAlternateCapturesIncludesBothNewestAndOldestCaptures() {
        List<WaybackCdxIngestionStrategy.CaptureRef> refs = List.of(
                new WaybackCdxIngestionStrategy.CaptureRef("20161013000000", "http://example.com/p"),
                new WaybackCdxIngestionStrategy.CaptureRef("20150501000000", "http://example.com/p"),
                new WaybackCdxIngestionStrategy.CaptureRef("20140301000000", "http://example.com/p"),
                new WaybackCdxIngestionStrategy.CaptureRef("20120801000000", "http://example.com/p"),
                new WaybackCdxIngestionStrategy.CaptureRef("20111027000000", "http://example.com/p")
        );

        List<WaybackCdxIngestionStrategy.CaptureRef> selected =
                WaybackCdxIngestionStrategy.selectAlternateCaptures(refs, 3);

        assertThat(selected).extracting(WaybackCdxIngestionStrategy.CaptureRef::timestamp)
                .containsExactly("20161013000000", "20111027000000", "20150501000000");
    }

    @Test
    void fallsBackToOlderClassicCaptureWhenPrimaryCaptureIsDynamicViewsShell() throws Exception {
        String postUrl = "http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html";
        String initialCdx = """
                [["timestamp","original"],
                 ["20161013171844","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"]]
                """;
        String alternateCdx = """
                [["timestamp","original"],
                 ["20161013171844","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"],
                 ["20150101000000","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"],
                 ["20140101000000","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"],
                 ["20130101000000","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"],
                 ["20111027145237","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"]]
                """;

        when(httpClient.fetchUtf8(contains("collapse=urlkey"))).thenReturn(initialCdx);
        when(httpClient.fetchUtf8(contains("collapse=digest"))).thenReturn(alternateCdx);
        when(httpClient.fetchUtf8("https://web.archive.org/web/20161013171844id_/" + postUrl)).thenReturn(DYNAMIC_VIEWS_HTML);
        when(httpClient.fetchUtf8("https://web.archive.org/web/20150101000000id_/" + postUrl)).thenReturn(DYNAMIC_VIEWS_HTML);
        when(httpClient.fetchUtf8("https://web.archive.org/web/20111027145237id_/" + postUrl)).thenReturn(CLASSIC_BLOGGER_HTML);

        List<RawPost> extracted = new ArrayList<>();
        int count = strategy.fetchAndConsume(blog, Set.of(), 10, extracted::add);

        assertThat(count).isEqualTo(1);
        assertThat(extracted).hasSize(1);
        assertThat(extracted.get(0).title()).isEqualTo("Bir məhkəmənin həsrətindəyəm");
        assertThat(extracted.get(0).waybackTimestamp()).isEqualTo("20111027145237");
        assertThat(extracted.get(0).rawText()).contains("siyasi məhbusların məhkəməsində idim");
    }
}

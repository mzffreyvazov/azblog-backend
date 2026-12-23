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

        when(httpClient.fetchUtf8(contains("feeds%2Fposts%2Fdefault"))).thenReturn("[]");
        when(httpClient.fetchUtf8(contains("collapse=urlkey"))).thenReturn(initialCdx);
        when(httpClient.fetchUtf8(contains("bir-mhkmnin-hsrtindym.html&output=json"))).thenReturn(alternateCdx);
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

    @Test
    void extractsFullArticlesFromArchivedBloggerAtomFeedXml() {
        String atomXml = """
                <?xml version='1.0' encoding='UTF-8'?>
                <?xml-stylesheet href="http://www.blogger.com/styles/atom.css" type="text/css"?>
                <feed xmlns='http://www.w3.org/2005/Atom' xmlns:media='http://search.yahoo.com/mrss/'>
                  <id>tag:blogger.com,1999:blog-3224737762095388195</id>
                  <title type='text'>Nə etməli?</title>
                  <entry>
                    <id>tag:blogger.com,1999:blog-3224737762095388195.post-8988422869623135253</id>
                    <published>2014-05-30T14:20:00.000+04:00</published>
                    <updated>2014-05-30T14:25:00.000+04:00</updated>
                    <category scheme='http://www.blogger.com/atom/ns#' term='siyasət'/>
                    <category scheme='http://www.blogger.com/atom/ns#' term='iran'/>
                    <title type='text'>İran səfiri Möhsün Pak Ayinin Stenli Eskuderoya dönməsi</title>
                    <content type='html'>&lt;div dir=&quot;ltr&quot;&gt;Möhsün Pak Ayini İran İslam Respublikasının bəlkə də dünyada ən zəif, iş bacarmaz kadrıdır. Bu yazı tam mətn olaraq Atom lentindən bərpa edilib və bütün abzasları ehtiva edir.&lt;/div&gt;</content>
                    <link rel='alternate' type='text/html' href='http://natig-adilov.blogspot.com/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html' title='İran səfiri'/>
                    <author><name>Natiq Adilov</name></author>
                    <media:thumbnail url='http://3.bp.blogspot.com/-FcsVu6z1DZU/U4jX9YO4pPI/AAAAAAAABgI/XaizM4j2qOU/s72-c/sd.jpg' height='72' width='72'/>
                  </entry>
                </feed>
                """;

        List<RawPost> posts = strategy.extractPostsFromArchivedFeedXml(
                blog, atomXml, "20161205181121", List.of("/search/"), List.of(), Set.of());

        assertThat(posts).hasSize(1);
        RawPost post = posts.get(0);
        assertThat(post.title()).isEqualTo("İran səfiri Möhsün Pak Ayinin Stenli Eskuderoya dönməsi");
        assertThat(post.canonicalUrl()).isEqualTo("http://natig-adilov.blogspot.com/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html");
        assertThat(post.rawText()).contains("tam mətn olaraq Atom lentindən bərpa edilib");
        assertThat(post.tags()).containsExactly("siyasət", "iran");
        assertThat(post.coverImageUrl()).isEqualTo("http://3.bp.blogspot.com/-FcsVu6z1DZU/U4jX9YO4pPI/AAAAAAAABgI/XaizM4j2qOU/s1600/sd.jpg");
        assertThat(post.waybackTimestamp()).isEqualTo("20161205181121");
    }

    @Test
    void recoversDynamicViewsPostFromArchivedFeedAndSkipsRedundantHtmlFetch() throws Exception {
        String feedPostUrl = "http://natig-adilov.blogspot.com/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html";
        String classicPostUrl = "http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html";
        String feedCdx = """
                [["timestamp","original"],
                 ["20161205181121","http://natig-adilov.blogspot.com/feeds/posts/default"]]
                """;
        String atomXml = """
                <?xml version='1.0' encoding='UTF-8'?>
                <feed xmlns='http://www.w3.org/2005/Atom'>
                  <title>Nə etməli?</title>
                  <entry>
                    <id>tag:blogger.com,1999:blog-1.post-1</id>
                    <published>2014-05-30T14:20:00.000+04:00</published>
                    <title>İran səfiri</title>
                    <content type='html'>&lt;p&gt;Tam mətn Atom lentindən bərpa edildi və kifayət qədər uzundur.&lt;/p&gt;</content>
                    <link rel='alternate' type='text/html' href='http://natig-adilov.blogspot.com/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html'/>
                    <author><name>Natiq Adilov</name></author>
                  </entry>
                </feed>
                """;
        String htmlCdx = """
                [["timestamp","original"],
                 ["20161013171844","http://natig-adilov.blogspot.com:80/2014/05/iran-sfiri-mohsun-pak-ayinin-stenli.html"],
                 ["20111027145237","http://natig-adilov.blogspot.com/2011/07/bir-mhkmnin-hsrtindym.html"]]
                """;

        when(httpClient.fetchUtf8(contains("feeds%2Fposts%2Fdefault"))).thenReturn(feedCdx);
        when(httpClient.fetchUtf8("https://web.archive.org/web/20161205181121id_/http://natig-adilov.blogspot.com/feeds/posts/default"))
                .thenReturn(atomXml);
        when(httpClient.fetchUtf8(contains("collapse=urlkey"))).thenReturn(htmlCdx);
        when(httpClient.fetchUtf8("https://web.archive.org/web/20111027145237id_/" + classicPostUrl))
                .thenReturn(CLASSIC_BLOGGER_HTML);

        List<RawPost> extracted = new ArrayList<>();
        int count = strategy.fetchAndConsume(blog, Set.of(), 0, extracted::add);

        assertThat(count).isEqualTo(2);
        assertThat(extracted).extracting(RawPost::canonicalUrl)
                .containsExactly(feedPostUrl, classicPostUrl);
    }

    @Test
    void resolveArchivedFeedQueryTargetAndSpreadCapturesCoverFullTimeline() {
        assertThat(WaybackCdxIngestionStrategy.resolveArchivedFeedQueryTarget(blog, "natig-adilov.blogspot.com"))
                .isEqualTo("natig-adilov.blogspot.com/feeds/posts/default");

        Blog wpBlog = new Blog();
        wpBlog.setBaseUrl("http://cavidqocali.wordpress.com/");
        assertThat(WaybackCdxIngestionStrategy.resolveArchivedFeedQueryTarget(wpBlog, "cavidqocali.wordpress.com"))
                .isEqualTo("cavidqocali.wordpress.com/feed/");

        List<WaybackCdxIngestionStrategy.CaptureRef> ten = List.of(
                new WaybackCdxIngestionStrategy.CaptureRef("2016", "u"),
                new WaybackCdxIngestionStrategy.CaptureRef("2015", "u"),
                new WaybackCdxIngestionStrategy.CaptureRef("2014", "u"),
                new WaybackCdxIngestionStrategy.CaptureRef("2013", "u"),
                new WaybackCdxIngestionStrategy.CaptureRef("2012", "u"),
                new WaybackCdxIngestionStrategy.CaptureRef("2011", "u")
        );
        List<WaybackCdxIngestionStrategy.CaptureRef> spread =
                WaybackCdxIngestionStrategy.selectSpreadCaptures(ten, 3);
        assertThat(spread).extracting(WaybackCdxIngestionStrategy.CaptureRef::timestamp)
                .containsExactly("2016", "2013", "2011");
    }
}

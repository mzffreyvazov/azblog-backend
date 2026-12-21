package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.ingestion.NoteworthyEvaluator;
import com.azblog.azblog_backend.ingestion.WaybackCdxIngestionStrategy;
import com.azblog.azblog_backend.media.AudioEmbed;
import com.azblog.azblog_backend.media.MediaAssetRepository;
import com.azblog.azblog_backend.media.MediaBackfillService;
import com.azblog.azblog_backend.media.MediaPreservationService;
import com.azblog.azblog_backend.media.MediaProperties;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VideoEmbedPreservationTest {

    private final ContentExtractor extractor = new ContentExtractor();
    private final MarkdownRendererService renderer = new MarkdownRendererService();
    private final NoteworthyEvaluator evaluator = new NoteworthyEvaluator();

    @Test
    void parsesModernLegacyAndWaybackVideoUrls() {
        assertThat(VideoEmbed.parseUrl("https://www.youtube.com/embed/aB_3-xY9_0z?rel=0"))
                .contains(new VideoEmbed(VideoEmbed.Provider.YOUTUBE, "aB_3-xY9_0z"));
        assertThat(VideoEmbed.parseUrl("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ"))
                .contains(new VideoEmbed(VideoEmbed.Provider.YOUTUBE, "dQw4w9WgXcQ"));
        assertThat(VideoEmbed.parseUrl("https://youtu.be/dQw4w9WgXcQ?t=42"))
                .contains(new VideoEmbed(VideoEmbed.Provider.YOUTUBE, "dQw4w9WgXcQ"));
        assertThat(VideoEmbed.parseUrl("http://www.youtube.com/v/aB_3-xY9_0z&hl=en&fs=1"))
                .contains(new VideoEmbed(VideoEmbed.Provider.YOUTUBE, "aB_3-xY9_0z"));
        assertThat(VideoEmbed.parseUrl("https://web.archive.org/web/20120512123456/http://www.youtube.com/v/aB_3-xY9_0z&hl=en"))
                .contains(new VideoEmbed(VideoEmbed.Provider.YOUTUBE, "aB_3-xY9_0z"));

        assertThat(VideoEmbed.parseUrl("https://player.vimeo.com/video/123456789?badge=0"))
                .contains(new VideoEmbed(VideoEmbed.Provider.VIMEO, "123456789"));
        assertThat(VideoEmbed.parseUrl("http://vimeo.com/moogaloop.swf?clip_id=98765432&server=vimeo.com"))
                .contains(new VideoEmbed(VideoEmbed.Provider.VIMEO, "98765432"));

        assertThat(VideoEmbed.parseUrl("https://www.dailymotion.com/embed/video/x7tgad0"))
                .contains(new VideoEmbed(VideoEmbed.Provider.DAILYMOTION, "x7tgad0"));
        assertThat(VideoEmbed.parseUrl("https://www.dailymotion.com/video/x7tgad0_sample-title"))
                .contains(new VideoEmbed(VideoEmbed.Provider.DAILYMOTION, "x7tgad0"));
        assertThat(VideoEmbed.parseUrl("https://dai.ly/x7tgad0"))
                .contains(new VideoEmbed(VideoEmbed.Provider.DAILYMOTION, "x7tgad0"));

        // Invalid / non-video / injection attempts must be rejected
        assertThat(VideoEmbed.parseUrl("https://evil.example/embed/dQw4w9WgXcQ")).isEmpty();
        assertThat(VideoEmbed.parseUrl("javascript:alert(1)")).isEmpty();
        assertThat(VideoEmbed.parseUrl("https://www.youtube.com/embed/short")).isEmpty();
    }

    @Test
    void extractsIframeFlashObjectAndOembedWhileStrippingSidebarAndUnknownIframes() {
        String html = """
                <html><body>
                <div class="sidebar">
                    <iframe src="https://www.youtube.com/embed/SIDEBAR1234"></iframe>
                </div>
                <div class="post-body">
                    <p>Bu yazıda köhnə bir video nümunəsinə baxırıq.</p>
                    <iframe src="https://www.youtube.com/embed/aB_3-xY9_0z" width="560" height="315"></iframe>
                    <object width="425" height="344">
                        <param name="movie" value="https://web.archive.org/web/20110401000000/http://www.youtube.com/v/dQw4w9WgXcQ&hl=en&fs=1"></param>
                        <embed src="http://www.youtube.com/v/dQw4w9WgXcQ&hl=en" type="application/x-shockwave-flash"></embed>
                    </object>
                    <p>https://vimeo.com/123456789</p>
                    <iframe src="https://www.facebook.com/plugins/like.php?href=test"></iframe>
                </div>
                </body></html>
                """;

        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "https://hipermilli.blogspot.com/2011/05/test.html", html, null, false);

        assertThat(extracted.markdown()).contains("::video[youtube](aB_3-xY9_0z)");
        assertThat(extracted.markdown()).contains("::video[youtube](dQw4w9WgXcQ)");
        assertThat(extracted.markdown()).contains("::video[vimeo](123456789)");
        assertThat(extracted.markdown()).doesNotContain("SIDEBAR1234");
        assertThat(extracted.markdown()).doesNotContain("facebook.com");
        assertThat(extracted.markdown()).doesNotContain("AZBLOGVIDEOTOKEN");
        assertThat(extracted.markdown()).doesNotContain("\\_");

        // Plain text and excerpt must remain clean of video directive tokens
        assertThat(extracted.plainText()).doesNotContain("::video");
        assertThat(extracted.plainText()).doesNotContain("AZBLOGVIDEOTOKEN");
        assertThat(extracted.excerpt()).contains("Bu yazıda köhnə bir video nümunəsinə baxırıq.");
    }

    @Test
    void rendersPrivacySafeVideoPlayersAndBlocksArbitraryIframes() {
        String md = """
                Giriş abzası.

                ::video[youtube](aB_3-xY9_0z)

                ::video[vimeo](123456789)

                https://youtu.be/dQw4w9WgXcQ

                <iframe src="https://evil.example/phish"></iframe>

                ::video[youtube](bad!id)
                """;

        String html = renderer.renderSafeHtml(md);

        // YouTube uses lightweight click-to-load privacy facade
        assertThat(html).contains("class=\"reader-video\"");
        assertThat(html).contains("data-embed-url=\"https://www.youtube-nocookie.com/embed/aB_3-xY9_0z?rel=0&amp;autoplay=1\"");
        assertThat(html).contains("https://i.ytimg.com/vi/aB_3-xY9_0z/hqdefault.jpg");
        assertThat(html).contains("https://www.youtube.com/watch?v=aB_3-xY9_0z");
        assertThat(html).contains("YouTube-da aç ↗");

        // Standalone bare youtu.be URL also upgrades to player
        assertThat(html).contains("data-embed-url=\"https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?rel=0&amp;autoplay=1\"");

        // Vimeo uses privacy-safe dnt=1 responsive iframe + fallback link
        assertThat(html).contains("https://player.vimeo.com/video/123456789?dnt=1");
        assertThat(html).contains("referrerpolicy=\"strict-origin-when-cross-origin\"");
        assertThat(html).contains("Vimeo-da aç ↗");

        // Raw arbitrary iframe and malformed directive must NOT render as iframes or video embeds
        assertThat(html).doesNotContain("evil.example");
        assertThat(html).doesNotContain("embed/bad!id");
        assertThat(html.split("class=\"reader-video\"", -1).length - 1).isEqualTo(3);
    }

    @Test
    void noteworthyEvaluatorAccountsForVideoEmbeds() {
        String commentaryText = "Bu video müstəqil musiqi səhnəsinin inkişafından bəhs edir. ".repeat(10);
        String mdWithVideo = commentaryText + "\n\n::video[youtube](aB_3-xY9_0z)";
        int words = extractor.countWords(commentaryText);
        assertThat(words).isBetween(60, 120);

        NoteworthyEvaluator.Evaluation commentaryEval = evaluator.evaluate(
                "Musiqi haqqında", mdWithVideo, commentaryText, words, List.of());
        assertThat(commentaryEval.flaggedForReview()).isFalse();

        // Very short pure video drop still goes to triage, with an informative video reason
        NoteworthyEvaluator.Evaluation shortDropEval = evaluator.evaluate(
                "Maraqlı klip", "Baxın:\n\n::video[youtube](aB_3-xY9_0z)", "Baxın:", 1, List.of());
        assertThat(shortDropEval.flaggedForReview()).isTrue();
        assertThat(shortDropEval.reason()).contains("Video yazı");
        assertThat(shortDropEval.reason()).contains("1 video");

        // Short SoundCloud post gets an informative audio reason; commentary + audio auto-publishes
        NoteworthyEvaluator.Evaluation shortAudioEval = evaluator.evaluate(
                "Mən obrazlara vuruluram",
                "Bu şeri çox sevirəm.\n\n::audio[soundcloud](tracks/7207938)",
                "Bu şeri çox sevirəm.",
                12,
                List.of());
        assertThat(shortAudioEval.flaggedForReview()).isTrue();
        assertThat(shortAudioEval.reason()).contains("Audio yazı");
        assertThat(shortAudioEval.reason()).contains("1 audio");

        NoteworthyEvaluator.Evaluation audioCommentaryEval = evaluator.evaluate(
                "Şeir qeydi",
                commentaryText + "\n\n::audio[soundcloud](tracks/7207938)",
                commentaryText,
                words,
                List.of());
        assertThat(audioCommentaryEval.flaggedForReview()).isFalse();
    }

    @Test
    void parsesSoundCloudSpotifyBandcampAndMixcloudUrlsSafely() {
        assertThat(AudioEmbed.parseUrl(
                "https://w.soundcloud.com/player/?url=http%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F7207938&auto_play=false"))
                .contains(new AudioEmbed(AudioEmbed.Provider.SOUNDCLOUD, "tracks/7207938"));
        assertThat(AudioEmbed.parseUrl(
                "http://player.soundcloud.com/player.swf?url=http%3A%2F%2Fapi.soundcloud.com%2Fplaylists%2F99123"))
                .contains(new AudioEmbed(AudioEmbed.Provider.SOUNDCLOUD, "playlists/99123"));
        assertThat(AudioEmbed.parseUrl(
                "https://web.archive.org/web/20120101000000/https://soundcloud.com/fallahverdi/bayanname"))
                .contains(new AudioEmbed(AudioEmbed.Provider.SOUNDCLOUD, "fallahverdi/bayanname"));
        assertThat(AudioEmbed.parseUrl("https://soundcloud.com/artist_one/sets/autumn-mix"))
                .contains(new AudioEmbed(AudioEmbed.Provider.SOUNDCLOUD, "artist_one/sets/autumn-mix"));

        assertThat(AudioEmbed.parseUrl("https://open.spotify.com/embed/track/4cOdK2wGLETKBW3PvgPWqT?utm_source=generator"))
                .contains(new AudioEmbed(AudioEmbed.Provider.SPOTIFY, "track/4cOdK2wGLETKBW3PvgPWqT"));
        assertThat(AudioEmbed.parseUrl("https://open.spotify.com/intl-tr/album/1DFixLWuPkv3KT3TnV35m3"))
                .contains(new AudioEmbed(AudioEmbed.Provider.SPOTIFY, "album/1DFixLWuPkv3KT3TnV35m3"));

        assertThat(AudioEmbed.parseUrl(
                "https://bandcamp.com/EmbeddedPlayer/album=1234567890/size=large/bgcol=ffffff/transparent=true/"))
                .contains(new AudioEmbed(AudioEmbed.Provider.BANDCAMP, "album/1234567890"));
        assertThat(AudioEmbed.parseUrl(
                "https://player-widget.mixcloud.com/widget/iframe/?hide_cover=1&feed=%2Fbakuradio%2Fgece-efiri%2F"))
                .contains(new AudioEmbed(AudioEmbed.Provider.MIXCLOUD, "bakuradio/gece-efiri"));

        // Invalid, reserved, traversal, or untrusted URLs must be rejected
        assertThat(AudioEmbed.parseUrl("https://soundcloud.com/discover/sets")).isEmpty();
        assertThat(AudioEmbed.parseUrl("https://soundcloud.com/artist/../etc")).isEmpty();
        assertThat(AudioEmbed.parseUrl("https://evil.example/tracks/7207938")).isEmpty();
        assertThat(AudioEmbed.parseUrl("javascript:alert(1)")).isEmpty();
        assertThat(AudioEmbed.parseUrl("https://open.spotify.com/track/tooshort")).isEmpty();
    }

    @Test
    void extractsSoundCloudIframeShortcodeFlashAndOtherAudioEmbeds() {
        String html = """
                <html><body>
                <aside class="sidebar">
                    <iframe src="https://w.soundcloud.com/player/?url=http%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F9999999"></iframe>
                </aside>
                <div class="entry-content">
                    <div class="cs-rating pd-rating"></div>
                    <p>Bu şeri çox sevirəm. Şeri dostum Kamal yazıb, Cici (Vüsalə) isə səsləndirib.</p>
                    <iframe width="100%" height="166" scrolling="no" frameborder="no"
                            src="https://w.soundcloud.com/player/?url=http%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F7207938&#038;auto_play=false"></iframe>
                    <object height="81" width="100%">
                        <param name="movie" value="http://player.soundcloud.com/player.swf"></param>
                        <param name="flashvars" value="url=http%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F123456"></param>
                    </object>
                    <p>[soundcloud url="https://soundcloud.com/fallahverdi/bayanname"]</p>
                    <iframe src="https://open.spotify.com/embed/track/4cOdK2wGLETKBW3PvgPWqT"></iframe>
                    <iframe src="https://bandcamp.com/EmbeddedPlayer/album=987654321/size=large/"></iframe>
                    <iframe src="https://player-widget.mixcloud.com/widget/iframe/?feed=%2Fbakuradio%2Fgece-efiri%2F"></iframe>
                    <div id="jp-post-flair" class="sharedaddy">Paylaş</div>
                </div>
                </body></html>
                """;

        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "https://telmansoy.wordpress.com/2010/11/20/m%c9%99n-obrazlara-vuruluram/", html, null, false);

        assertThat(extracted.markdown()).contains("::audio[soundcloud](tracks/7207938)");
        assertThat(extracted.markdown()).contains("::audio[soundcloud](tracks/123456)");
        assertThat(extracted.markdown()).contains("::audio[soundcloud](fallahverdi/bayanname)");
        assertThat(extracted.markdown()).contains("::audio[spotify](track/4cOdK2wGLETKBW3PvgPWqT)");
        assertThat(extracted.markdown()).contains("::audio[bandcamp](album/987654321)");
        assertThat(extracted.markdown()).contains("::audio[mixcloud](bakuradio/gece-efiri)");
        assertThat(extracted.markdown()).doesNotContain("9999999");
        assertThat(extracted.markdown()).doesNotContain("AZBLOGAUDIOTOKEN");
        assertThat(extracted.plainText()).isEqualTo("Bu şeri çox sevirəm. Şeri dostum Kamal yazıb, Cici (Vüsalə) isə səsləndirib.");
        assertThat(extracted.wordCount()).isEqualTo(12);
    }

    @Test
    void rendersSafeAudioPlayersAndBlocksMalformedOrArbitraryAudioDirectives() {
        String md = """
                Bu şeri çox sevirəm.

                ::audio[soundcloud](tracks/7207938)

                ::audio[soundcloud](artist_one/sets/autumn-mix)

                ::audio[spotify](track/4cOdK2wGLETKBW3PvgPWqT)

                ::audio[bandcamp](album/987654321)

                https://soundcloud.com/fallahverdi/bayanname

                ::audio[soundcloud](discover/sets)

                <iframe src="https://w.soundcloud.com/player/?url=https://evil.example/xss"></iframe>
                """;

        String html = renderer.renderSafeHtml(md);

        assertThat(html).contains("class=\"reader-audio\"");
        assertThat(html).contains("data-audio-provider=\"soundcloud\"");
        assertThat(html).contains("src=\"https://w.soundcloud.com/player/?url=https%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F7207938");
        assertThat(html).contains("reader-audio-frame--playlist");
        assertThat(html).contains("src=\"https://open.spotify.com/embed/track/4cOdK2wGLETKBW3PvgPWqT?utm_source=generator\"");
        assertThat(html).contains("Spotify-da aç ↗");
        assertThat(html).contains("src=\"https://bandcamp.com/EmbeddedPlayer/album=987654321/");
        assertThat(html).contains("https://soundcloud.com/fallahverdi/bayanname");
        assertThat(html).contains("SoundCloud-da aç ↗");
        assertThat(html).doesNotContain("evil.example");
        assertThat(html).doesNotContain("discover%2Fsets");
        assertThat(html).doesNotContain("style=");
        assertThat(html.split("class=\"reader-audio\"", -1).length - 1).isEqualTo(5);
        assertThat(html.split("<iframe", -1).length - 1).isEqualTo(5);
    }

    @Test
    void repairPostMediaRecoversSoundCloudEmbedForSinglePost() throws Exception {
        BlogRepository blogRepository = mock(BlogRepository.class);
        PostRepository postRepository = mock(PostRepository.class);
        ArchivedBodyRepository archivedBodyRepository = mock(ArchivedBodyRepository.class);
        MediaAssetRepository mediaAssetRepository = mock(MediaAssetRepository.class);
        MediaPreservationService mediaPreservationService = mock(MediaPreservationService.class);
        IngestionHttpClient httpClient = mock(IngestionHttpClient.class);
        WaybackCdxIngestionStrategy waybackStrategy = mock(WaybackCdxIngestionStrategy.class);
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);

        Blog blog = new Blog();
        blog.setName("Ülvi Telmansoy");
        blog.setActivityStatus(ActivityStatus.DORMANT_LIVE);
        blog.setHostingMode(HostingMode.ARCHIVED_MIRROR);

        Post post = new Post();
        ReflectionTestUtils.setField(post, "id", 3017L);
        post.setBlog(blog);
        post.setTitle("Mən obrazlara vuruluram");
        post.setCanonicalUrl("https://telmansoy.wordpress.com/2010/11/20/m%c9%99n-obrazlara-vuruluram/");
        post.setWordCount(12);
        post.setCurationStatus(CurationStatus.PENDING);

        ArchivedBody body = new ArchivedBody();
        ReflectionTestUtils.setField(body, "postId", 3017L);
        body.setPost(post);
        body.setBodyMarkdown("Bu şeri çox sevirəm. Şeri dostum Kamal yazıb, Cici (Vüsalə) isə səsləndirib.");

        String liveHtml = """
                <html><body>
                <div class="entry-content">
                    <p>Bu şeri çox sevirəm. Şeri dostum Kamal yazıb, Cici (Vüsalə) isə səsləndirib.</p>
                    <iframe width="100%" height="166"
                            src="https://w.soundcloud.com/player/?url=http%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F7207938&#038;auto_play=false"></iframe>
                </div>
                </body></html>
                """;

        when(postRepository.findByIdWithBlog(3017L)).thenReturn(Optional.of(post));
        when(archivedBodyRepository.findById(3017L)).thenReturn(Optional.of(body));
        when(archivedBodyRepository.save(any(ArchivedBody.class))).thenAnswer(inv -> inv.getArgument(0));
        when(httpClient.fetchUtf8(post.getCanonicalUrl())).thenReturn(liveHtml);
        when(mediaPreservationService.preserveMediaForPost(eq(post), any(ArchivedBody.class), eq(true)))
                .thenReturn(new MediaPreservationService.PreservationResult(0, 0));

        MediaBackfillService service = new MediaBackfillService(
                blogRepository, postRepository, archivedBodyRepository, mediaAssetRepository,
                mediaPreservationService, new MediaProperties(), httpClient, new IngestionProperties(),
                extractor, waybackStrategy, evaluator, txTemplate
        );

        MediaBackfillService.PostRepairSummary summary = service.repairPostMedia(3017L);

        assertThat(summary.reExtracted()).isTrue();
        assertThat(summary.embedsFound()).isEqualTo(1);
        assertThat(summary.storedImages()).isZero();
        assertThat(body.getBodyMarkdown()).contains("::audio[soundcloud](tracks/7207938)");
        assertThat(post.getReviewReason()).contains("Audio yazı");
        verify(archivedBodyRepository).save(body);
        verify(postRepository).save(post);
    }
}

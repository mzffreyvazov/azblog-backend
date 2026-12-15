package com.azblog.azblog_backend;

import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.NoteworthyEvaluator;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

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
    }
}

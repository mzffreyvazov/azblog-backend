package com.azblog.azblog_backend;

import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ContentAndMarkdownTest {

    @Test
    void contentExtractorPreservesAzerbaijaniUtf8AndStripsBoilerplate() {
        ContentExtractor extractor = new ContentExtractor();
        String html = """
                <html lang="az">
                <body>
                <div class="post">
                  <div class="main">
                    <p>Lent.az-ın verdiyi xəbərə görə müğənni Elza Seyidcahan heyvanlar üçün konsert verəcək.</p>
                    <p>Şəhərdə böyük maraq doğuran bu təşəbbüs haqqında ətraflı məlumat paylaşılıb.</p>
                    <div class="wpadvert">Advertisement here</div>
                    <div id="jp-post-flair"><a href="#">Facebook</a></div>
                    <img src="http://example.com/broken.jpg" alt="broken"/>
                  </div>
                </div>
                </body>
                </html>
                """;

        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "http://alinovruzov.com/2009/04/05/05animals/", html, null, true);

        assertThat(extracted.plainText()).contains("xəbərə görə", "üçün", "Şəhərdə", "ətraflı");
        assertThat(extracted.plainText()).doesNotContain("Advertisement here");
        assertThat(extracted.markdown()).doesNotContain("broken.jpg");
        assertThat(extracted.wordCount()).isGreaterThan(10);
    }

    @Test
    void markdownRendererSanitizesUnsafeHtml() {
        MarkdownRendererService renderer = new MarkdownRendererService();
        String md = """
                ## Başlıq əğşçöüı

                Mətn [keçid](https://example.az) və <script>alert('xss')</script> burada.
                """;

        String html = renderer.renderSafeHtml(md);
        assertThat(html).contains("Başlıq əğşçöüı");
        assertThat(html).contains("<a href=\"https://example.az\"");
        assertThat(html).doesNotContain("<script>");
    }
}

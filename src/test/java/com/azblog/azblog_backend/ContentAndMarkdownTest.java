package com.azblog.azblog_backend;

import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.NoteworthyEvaluator;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import org.junit.jupiter.api.Test;

import java.util.List;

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
    void normalizeAuthorCollapsesBilingualDuplicatesAndKeepsRegularNames() {
        ContentExtractor extractor = new ContentExtractor();
        assertThat(extractor.normalizeAuthor("Shalala Mammadova Şəlalə Məmmədova")).isEqualTo("Şəlalə Məmmədova");
        assertThat(extractor.normalizeAuthor("Atakhan Abilov Ataxan Əbilov")).isEqualTo("Ataxan Əbilov");
        assertThat(extractor.normalizeAuthor("Tabib Huseynov Təbib Hüseynov")).isEqualTo("Təbib Hüseynov");
        assertThat(extractor.normalizeAuthor("BRI Economic Team BAİ İqtisadi Qrupu")).isEqualTo("BAİ İqtisadi Qrupu");
        assertThat(extractor.normalizeAuthor("BRI History Studies Group BAİ Tarix Araşdırmaları Qrupu"))
                .isEqualTo("BAİ Tarix Araşdırmaları Qrupu");
        assertThat(extractor.normalizeAuthor("Araz Bagirov")).isEqualTo("Araz Bagirov");
        assertThat(extractor.normalizeAuthor("Əli Novruzov")).isEqualTo("Əli Novruzov");
    }

    @Test
    void noteworthyEvaluatorFlagsShortNewsClippingsAndAutoPublishesEssays() {
        NoteworthyEvaluator evaluator = new NoteworthyEvaluator();

        NoteworthyEvaluator.Evaluation newsBlurb = evaluator.evaluate(
                "Heyvanlar üçün konsert",
                "Lent.az-ın verdiyi xəbərə görə müğənni konsert verəcək.",
                "Lent.az-ın verdiyi xəbərə görə müğənni konsert verəcək.",
                87,
                List.of("Şou-biznes")
        );
        assertThat(newsBlurb.flaggedForReview()).isTrue();
        assertThat(newsBlurb.reason()).contains("87 söz");

        NoteworthyEvaluator.Evaluation essay = evaluator.evaluate(
                "Düpen – ədəbiyyatda ilk detektiv obrazı",
                "Para 1 text that is substantive enough.\n\nPara 2 text that is substantive enough.\n\nPara 3 text that is substantive enough.\n\nPara 4 text that is substantive enough.",
                "Kavaler Ogüst Düpen ədəbiyyat tarixində ilk xəfiyyə obrazı...",
                260,
                List.of("Ədəbiyyat", "Kitablar")
        );
        assertThat(essay.flaggedForReview()).isFalse();
        assertThat(essay.reason()).isNull();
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

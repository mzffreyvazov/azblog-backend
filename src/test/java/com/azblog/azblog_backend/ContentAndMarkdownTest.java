package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.ExtractionConfig;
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

    @Test
    void contentExtractorPreservesMeaningfulImagesAndCaptionsWhileStrippingTrackers() {
        ContentExtractor extractor = new ContentExtractor();
        String html = """
                <html lang="az">
                <body>
                <article>
                  <p>Azərbaycanda köhnə bloq mədəniyyəti haqqında uzun və ətraflı məqalə mətni burada davam edir.</p>
                  <figure>
                    <img src="/uploads/baku-1999.jpg" alt="Bakı küçəsi" />
                    <figcaption>Bakı, 1999-cu il</figcaption>
                  </figure>
                  <img src="https://stats.wordpress.com/b.gif?v=noscript" width="1" height="1" />
                  <img src="https://secure.gravatar.com/blavatar/abc123?s=32" />
                  <p>İkinci abzas da kifayət qədər mətn ehtiva edir ki, Readability bunu əsas məzmun kimi qəbul etsin.</p>
                </article>
                </body>
                </html>
                """;

        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "https://example.az/2010/01/test/", html, null, false);

        assertThat(extracted.markdown()).contains("https://example.az/uploads/baku-1999.jpg");
        assertThat(extracted.markdown()).contains("Bakı, 1999-cu il");
        assertThat(extracted.markdown()).doesNotContain("stats.wordpress.com");
        assertThat(extracted.markdown()).doesNotContain("gravatar.com/blavatar");
    }

    @Test
    void markdownRendererAllowsLocalMediaFiguresAndStripsExternalImages() {
        MarkdownRendererService renderer = new MarkdownRendererService();
        String hash = "a".repeat(64);
        String md = """
                Məqalənin giriş hissəsi.

                ![Bakı](%s "Bakı, 1999")

                ![Xarici](https://evil.example/track.png)

                ![XSS](javascript:alert(1))
                """.formatted("/media/" + hash + ".jpg");

        String html = renderer.renderSafeHtml(md);
        assertThat(html).contains("<figure class=\"reader-figure\">");
        assertThat(html).contains("src=\"/media/" + hash + ".jpg\"");
        assertThat(html).contains("loading=\"lazy\"");
        assertThat(html).contains("<figcaption>Bakı, 1999</figcaption>");
        assertThat(html).doesNotContain("evil.example");
        assertThat(html).doesNotContain("javascript:");
    }

    @Test
    void contentExtractorStripsBloggerPopularPostsWidgetAndEmptyEditorLinks() {
        ContentExtractor extractor = new ContentExtractor();
        String bloggerHtml = """
                <html lang="az">
                <body>
                <main class="centered-bottom" id="main">
                  <div class="main section" id="page_body">
                    <div class="widget Blog" id="Blog1">
                      <article class="post-outer-container">
                        <div class="post-outer">
                          <div class="post-title-container"><h3 class="post-title">Umberto Eco Qızılgülün adı</h3></div>
                          <div class="post-body entry-content float-container" id="post-body-4328028864884403528">
                            <div>Kitab haqqında əsl məqalə mətni burada başlayır və postmodernizm haqqında ətraflı bəhs edir.</div>
                            <a href="https://www.blogger.com/blogger.g?blogID=1584072242565068814"></a>
                            <img src="http://4.bp.blogspot.com/-abc/s1600/book.jpg" />
                            <div>Kitab "Qanun" nəşriyyatı tərəfindən Azərbaycan dilinə çap olunmuşdur.</div>
                          </div>
                          <div class="post-bottom">
                            <div class="post-footer"><div class="byline post-labels">ETİKETLER: UMBERTO ECO</div></div>
                          </div>
                        </div>
                      </article>
                    </div>
                    <div class="widget PopularPosts" id="PopularPosts1">
                      <h3 class="title">Bu blogdaki popüler yayınlar</h3>
                      <div role="feed">
                        <article class="post" role="article">
                          <h3 class="post-title"><a href="http://ilkinhajiyev.blogspot.com/2011/10/xeyal-qurmaq-pisdir.html">Yağış kimi gəldi tenhaliq</a></h3>
                          <div class="container post-body entry-content" id="post-snippet-2499666764609147218">
                            Xəyal qurmaq pisdir.. İnsan xəyal qurduqca həyatı sevir və digər populyar məqalə parçası...
                          </div>
                        </article>
                      </div>
                    </div>
                  </div>
                </main>
                </body>
                </html>
                """;

        ExtractionConfig config = new ExtractionConfig();
        config.setContentSelector("#Blog1 .post-body, .post-body[id^='post-body-']");

        for (ExtractionConfig cfg : new ExtractionConfig[]{config, null}) {
            ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                    "http://ilkinhajiyev.blogspot.com/2014/03/umberto-eco-qzlgulun-ad.html",
                    bloggerHtml,
                    cfg,
                    false
            );
            assertThat(extracted.plainText()).contains("Kitab haqqında əsl məqalə mətni", "Qanun");
            assertThat(extracted.plainText()).doesNotContain("popüler yayınlar", "Yağış kimi gəldi", "Xəyal qurmaq pisdir", "ETİKETLER");
            assertThat(extracted.markdown()).contains("book.jpg");
            assertThat(extracted.markdown()).doesNotContain("blogger.g?blogID", "xeyal-qurmaq-pisdir.html", "Bu blogdaki popüler");
        }
    }

    @Test
    void resolveCanonicalAuthorUnifiesGenericAndVariantAuthorNames() {
        ContentExtractor extractor = new ContentExtractor();
        assertThat(extractor.resolveCanonicalAuthor("Admin", "Araz Yusubov")).isEqualTo("Araz Yusubov");
        assertThat(extractor.resolveCanonicalAuthor("ilkinhajiyev", "İlkin Hacıyev")).isEqualTo("İlkin Hacıyev");
        assertThat(extractor.resolveCanonicalAuthor("Ilkin Haciyev", "İlkin Hacıyev")).isEqualTo("İlkin Hacıyev");
        assertThat(extractor.resolveCanonicalAuthor("Amrah Jafarov Əmrah Cəfərov", null)).isEqualTo("Əmrah Cəfərov");
        assertThat(extractor.resolveCanonicalAuthor("Akif Gurbanov Akif Qurbanov", null)).isEqualTo("Akif Qurbanov");
        assertThat(extractor.resolveCanonicalAuthor("Ataxan Əbilov", null)).isEqualTo("Ataxan Əbilov");
        assertThat(extractor.resolveCanonicalAuthor("Araz Əliyev", null)).isEqualTo("Araz Əliyev");
        assertThat(extractor.resolveCanonicalAuthor("Cavid Ağa", "Rasional")).isEqualTo("Cavid Ağa");
    }

    @Test
    void markdownRendererUnwrapsAllBoldArticlesAndCleansLegacyGalleries() {
        MarkdownRendererService renderer = new MarkdownRendererService();

        String allBoldMd = """
                ### Umberto Eco "Qızılgülün adı"

                **Dəyərli dostlar, sizə təqdim etmək istədiyim kitab Umberto Eco haqqında uzun bir yazıdır və demək olar ki bütün abzaslar qalın şriftlə yazılıb.**

                **Bu roman intellektual postmodernizmin ən parlaq nümunələrindən biri sayılır və Azərbaycan oxucusu üçün çox maraqlı ola bilər.**
                """;
        String renderedAllBold = renderer.renderSafeHtml(allBoldMd);
        assertThat(renderedAllBold).doesNotContain("<strong>");
        assertThat(renderedAllBold).contains("Dəyərli dostlar");
        assertThat(renderedAllBold).contains("<h3>");

        String selectiveBoldMd = """
                Bu normal abzas kifayət qədər uzun mətn ehtiva edir ki, ümumi yazının əsas hissəsi adi şriftlə qalsın və oxunaqlı görünsün.

                Burada yalnız **vacib ifadə** vurğulanıb, qalan cümlələr isə tamamilə normal qalınlıqdadır.
                """;
        String renderedSelective = renderer.renderSafeHtml(selectiveBoldMd);
        assertThat(renderedSelective).contains("<strong>vacib ifadə</strong>");

        String galleryMd = """
                [![](/media/%s.jpg)](https://example.com/photo/)
                :
                    Snowstorm -- first snowflakes the night before.
                {#gallery-14-7-18}
                """.formatted("a".repeat(64));
        String renderedGallery = renderer.renderSafeHtml(galleryMd);
        assertThat(renderedGallery).contains("<figure class=\"reader-figure\">");
        assertThat(renderedGallery).contains("<figcaption>Snowstorm -- first snowflakes the night before.</figcaption>");
        assertThat(renderedGallery).doesNotContain("{#gallery-");
    }

    @Test
    void contentExtractorNormalizesAllBoldPostsAndExtractsGalleryCaptions() {
        ContentExtractor extractor = new ContentExtractor();
        String html = """
                <div id="Blog1"><div class="post-body entry-content" id="post-body-99">
                  <b>Bu yazının demək olar ki hər cümləsi müəllif tərəfindən tamamilə qalın şriftlə formatlanıb və oxunuşu ağırlaşdırır.</b>
                  <p><b>İkinci abzas da tamamilə qalın şriftlə davam edir və normal oxucu rejimi üçün təmizlənməlidir.</b></p>
                  <dl class="gallery-item">
                    <dt><img src="https://example.az/snow.jpg" width="1024" height="768" /></dt>
                    <dd class="wp-caption-text">First snow in Baku</dd>
                  </dl>
                </div></div>
                """;
        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "https://ilkinhajiyev.blogspot.com/2014/03/test.html", html, null, false);
        assertThat(extracted.markdown()).doesNotContain("**Bu yazının");
        assertThat(extracted.markdown()).contains("https://example.az/snow.jpg", "First snow in Baku");
    }

    @Test
    void contentExtractorExtractsElementorJetpackImageAndCaptionCleanly() {
        ContentExtractor extractor = new ContentExtractor();
        MarkdownRendererService renderer = new MarkdownRendererService();

        String html = """
                <html lang="az">
                <body>
                <article id="post-906">
                  <div class="entry-content clr" itemprop="text">
                    <div data-elementor-type="wp-post" data-elementor-id="906" class="elementor elementor-906">
                      <div class="elementor-element elementor-widget elementor-widget-image">
                        <div class="elementor-widget-container">
                          <div class="elementor-image">
                            <figure class="wp-caption">
                              <img width="1920" height="1080"
                                   src="https://i0.wp.com/rasional.org/wp-content/uploads/2021/04/Untitled.png?fit=1920%2C1080&amp;ssl=1"
                                   data-lazy-src="https://i0.wp.com/rasional.org/wp-content/uploads/2021/04/Untitled.png?fit=1920%2C1080&amp;ssl=1&amp;is-pending-load=1"
                                   alt="" loading="lazy" />
                              <figcaption class="widget-image-caption wp-caption-text">1967-ci ildə Kathrine Switzer Boston Marafonunda iştirak edən ilk qadın idi. Xalq 5 ilə hazır oldu.</figcaption>
                            </figure>
                          </div>
                        </div>
                      </div>
                      <div class="elementor-element elementor-widget elementor-widget-text-editor">
                        <div class="elementor-widget-container">
                          <p>Yeni, ələlxüsus da proqressiv fikirlər səsləndirənlər tez-tez “xalq buna hazır deyil” iradı ilə qarşılaşırlar.</p>
                        </div>
                      </div>
                    </div>
                  </div>
                </article>
                </body>
                </html>
                """;

        ExtractionConfig config = new ExtractionConfig(List.of(), "article div.entry-content, div.entry-content", null);
        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "https://rasional.org/columns/xalq-hazir-deyil-iddiasi-barede/",
                html,
                config,
                false
        );

        String expectedImageUrl = "https://i0.wp.com/rasional.org/wp-content/uploads/2021/04/Untitled.png?fit=1920%2C1080&ssl=1";
        assertThat(extracted.markdown()).contains(expectedImageUrl);
        assertThat(extracted.markdown()).doesNotContain("is-pending-load=1");
        assertThat(extracted.markdown()).contains("1967-ci ildə Kathrine Switzer Boston Marafonunda iştirak edən ilk qadın idi. Xalq 5 ilə hazır oldu.");
        assertThat(extracted.plainText()).contains("Yeni, ələlxüsus da proqressiv fikirlər səsləndirənlər");

        String localMarkdown = extracted.markdown().replace(expectedImageUrl, "/media/" + "c".repeat(64) + ".png");
        String rendered = renderer.renderSafeHtml(localMarkdown);
        assertThat(rendered).contains("<figure class=\"reader-figure\">");
        assertThat(rendered).contains("src=\"/media/" + "c".repeat(64) + ".png\"");
        assertThat(rendered).contains("<figcaption>1967-ci ildə Kathrine Switzer Boston Marafonunda iştirak edən ilk qadın idi. Xalq 5 ilə hazır oldu.</figcaption>");
    }
}

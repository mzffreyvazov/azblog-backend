package com.azblog.azblog_backend.text;

import com.azblog.azblog_backend.author.AuthorNameNormalizer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextAndAuthorNormalizerTest {

    @Test
    void azTextNormalizerFoldsAzerbaijaniCharactersAndWhitespace() {
        assertThat(AzTextNormalizer.azNormalize("Ədəbiyyat, İŞIĞ, ÇÖL, Ümid"))
                .isEqualTo("edebiyyat, isig, col, umid");
        assertThat(AzTextNormalizer.cleanWhitespace("  salam\u00A0  dunya \n "))
                .isEqualTo("salam dunya");
    }

    @Test
    void authorNameNormalizerCollapsesBilingualAndGenericAuthors() {
        AuthorNameNormalizer normalizer = new AuthorNameNormalizer();
        assertThat(normalizer.normalizeAuthor("Shalala Mammadova Şəlalə Məmmədova"))
                .isEqualTo("Şəlalə Məmmədova");
        assertThat(normalizer.resolveCanonicalAuthor("briadmin", "BAİ Qrupu"))
                .isEqualTo("BAİ Qrupu");
        assertThat(normalizer.isGenericAuthor("admin")).isTrue();
        assertThat(normalizer.isGenericAuthor("Əli Novruzov")).isFalse();
    }

    @Test
    void htmlEmphasisNormalizerUnwrapsWallOfBoldAndPreservesHeadings() {
        String longBody = "Bu məqalənin mətni kifayət qədər uzundur və bütün abzas boyunca qalın yazılıb ki, normalizator işə düşsün və yalnız lazımsız vurğunu təmizləsin.";
        Document doc = Jsoup.parseBodyFragment(
                "<h2>Başlıq <strong>qalmalı</strong></h2><p><strong>" + longBody + "</strong></p>");

        HtmlEmphasisNormalizer.normalizeExcessiveEmphasis(doc);

        assertThat(doc.select("p strong")).isEmpty();
        assertThat(doc.select("h2 strong")).hasSize(1);
        assertThat(doc.selectFirst("p").text()).isEqualTo(longBody);
    }
}

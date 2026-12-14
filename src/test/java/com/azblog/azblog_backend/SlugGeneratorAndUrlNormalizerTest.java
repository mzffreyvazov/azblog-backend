package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.SlugGenerator;
import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class SlugGeneratorAndUrlNormalizerTest {

    @Test
    void slugGeneratorTransliteratesAzerbaijaniCharactersCleanly() {
        assertThat(SlugGenerator.toSlug("Əli Novruzov")).isEqualTo("eli-novruzov");
        assertThat(SlugGenerator.toSlug("Azadlıqdan qaçış – Şəlalə Məmmədova, Çiçək və Üfüq"))
                .isEqualTo("azadliqdan-qacis-selale-memmedova-cicek-ve-ufuq");
        assertThat(SlugGenerator.toSlug("İqtisadiyyat və Ğəribə İşıq")).isEqualTo("iqtisadiyyat-ve-geribe-isiq");
    }

    @Test
    void urlNormalizerStripsUtmParamsFragmentsAndDefaultPorts() {
        String raw = "https://bakuresearchinstitute.org:443/erik-fromm/?utm_source=rss&utm_medium=rss#comments";
        assertThat(UrlNormalizer.normalize(raw))
                .isEqualTo("https://bakuresearchinstitute.org/erik-fromm/");
    }

    @Test
    void urlNormalizerAlignsSchemeForSameHostBlog() {
        String httpsUrl = "https://alinovruzov.com/2009/04/05/05animals/";
        String httpUrl = "http://alinovruzov.com:80/2009/04/05/05animals/";
        String baseUrl = "http://alinovruzov.com/";

        assertThat(UrlNormalizer.normalizeForBlog(httpsUrl, baseUrl))
                .isEqualTo("http://alinovruzov.com/2009/04/05/05animals/");
        assertThat(UrlNormalizer.normalizeForBlog(httpUrl, baseUrl))
                .isEqualTo("http://alinovruzov.com/2009/04/05/05animals/");
    }

    @Test
    void urlNormalizerCanonicalizesBlogspotCcTldsAndBuildsDedupKeys() {
        String azUrl = "http://ilkinhajiyev.blogspot.az/2011/05/yeni-yazi.html?utm_source=feed";
        String comUrl = "https://ilkinhajiyev.blogspot.com/2011/05/yeni-yazi.html";
        String baseUrl = "https://ilkinhajiyev.blogspot.com/";

        assertThat(UrlNormalizer.normalizeForBlog(azUrl, baseUrl)).isEqualTo(comUrl);
        assertThat(UrlNormalizer.dedupKey(azUrl)).isEqualTo(UrlNormalizer.dedupKey(comUrl));

        OffsetDateTime dt = OffsetDateTime.of(2011, 5, 10, 14, 30, 0, 0, ZoneOffset.UTC);
        assertThat(UrlNormalizer.titleDateKey("Şəhərdə bir gün!", dt))
                .isEqualTo("şəhərdəbirgün|2011-05-10");
    }

    @Test
    void urlNormalizerDoesNotDoubleEncodePercentEscapes() {
        String encoded = "https://rasional.org/columns/niy%C9%99-t%C9%99hqir-ifad%C9%99-azadligidir/";
        String lowerEncoded = "https://rasional.org/columns/niy%c9%99-t%c9%99hqir-ifad%c9%99-azadligidir/";
        String decoded = "https://rasional.org/columns/niyə-təhqir-ifadə-azadligidir/";

        assertThat(UrlNormalizer.normalize(encoded)).isEqualTo(encoded);
        assertThat(UrlNormalizer.normalizeForBlog(encoded, "https://rasional.org/")).isEqualTo(encoded);
        assertThat(UrlNormalizer.dedupKey(encoded)).isEqualTo(UrlNormalizer.dedupKey(lowerEncoded));
        assertThat(UrlNormalizer.dedupKey(encoded)).isEqualTo(UrlNormalizer.dedupKey(decoded));
    }
}

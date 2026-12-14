package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.SlugGenerator;
import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import org.junit.jupiter.api.Test;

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
}

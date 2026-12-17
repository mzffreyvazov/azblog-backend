package com.azblog.azblog_backend.post;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FeedQueryRepositoryPrefixTsQueryTest {

    @Test
    void normalizesAzerbaijaniDiacriticsAndBuildsPrefixTokens() {
        assertThat(FeedQueryRepository.buildPrefixTsQuery("Ədəbiyyat və Şeir"))
                .isEqualTo("edebiyyat:* & ve:* & seir:*");
        assertThat(FeedQueryRepository.buildPrefixTsQuery("Ğğ İı Öö Üü Çç Şş"))
                .isEqualTo("gg:* & ii:* & oo:* & uu:* & cc:* & ss:*");
    }

    @Test
    void stripsTsQueryOperatorsAndPunctuationSafely() {
        assertThat(FeedQueryRepository.buildPrefixTsQuery("şəhər! & (bakı):* 'test' | \\foo"))
                .isEqualTo("seher:* & baki:* & test:* & foo:*");
    }

    @Test
    void returnsEmptyForNullBlankOrPunctuationOnlyQueries() {
        assertThat(FeedQueryRepository.buildPrefixTsQuery(null)).isEmpty();
        assertThat(FeedQueryRepository.buildPrefixTsQuery("   ")).isEmpty();
        assertThat(FeedQueryRepository.buildPrefixTsQuery("!!! --- & | () : * ' \"")).isEmpty();
    }

    @Test
    void deduplicatesAndCapsTokensAtTwelve() {
        assertThat(FeedQueryRepository.buildPrefixTsQuery("baki BAKI şəhər"))
                .isEqualTo("baki:* & seher:*");

        String manyTokens = "t1 t2 t3 t4 t5 t6 t7 t8 t9 t10 t11 t12 t13 t14";
        assertThat(FeedQueryRepository.buildPrefixTsQuery(manyTokens).split(" & "))
                .hasSize(12)
                .endsWith("t12:*");
    }
}

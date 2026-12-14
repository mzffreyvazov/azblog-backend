package com.azblog.azblog_backend;

import com.azblog.azblog_backend.topic.TopicClassifier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TopicClassifierTest {

    private final TopicClassifier classifier = new TopicClassifier();

    @Test
    void azNormalizeMapsAllAzerbaijaniLettersWithoutCombiningDots() {
        assertThat(TopicClassifier.azNormalize("Ədəbiyyat, İqtisadiyyat, Şəki, Çay, Ölkə, Ümid, Ğ"))
                .isEqualTo("edebiyyat, iqtisadiyyat, seki, cay, olke, umid, g");
        assertThat(TopicClassifier.azNormalize("IĞDIR İŞIĞI"))
                .isEqualTo("igdir isigi");
    }

    @Test
    void classifiesEconomyPostWithAgglutinativeTitleAndTags() {
        List<String> topics = classifier.classify(
                "Azərbaycan iqtisadiyyatında investisiya fəallığının dinamikası",
                List.of("FİKİR", "iqtisadiyyat", "NewsLatter(AZ)"),
                "Büdcə gəlirləri və sahibkarlıq mühiti haqqında.",
                "",
                "BAİ İqtisadi Qrupu"
        );

        assertThat(topics).contains("iqtisadiyyat");
        assertThat(topics.size()).isBetween(1, 3);
    }

    @Test
    void classifiesLiteratureAndCinemaPostsFromTagsAndTitle() {
        List<String> litTopics = classifier.classify(
                "Seymur Baycanın yeni romanı və ədəbi tənqid",
                List.of("Ədəbiyyat", "Kitablar", "Ədəbi tənqid"),
                "",
                "",
                "Əli Novruzov"
        );
        assertThat(litTopics).contains("edebiyyat");

        List<String> cinemaTopics = classifier.classify(
                "Azərbaycan kinosunun problemi",
                List.of("Cəmiyyət", "FİKİR", "Azərbaycan", "Kino"),
                "Müasir rejissorlar və film festivalları barədə qeydlər.",
                "",
                "Baku Research Institute"
        );
        assertThat(cinemaTopics).contains("kino-musiqi");
    }

    @Test
    void fallsBackToFerdiEsseWhenNoStrongDomainSignalsMatch() {
        List<String> topics = classifier.classify(
                "Xalq hazır deyil iddiası barədə",
                List.of(),
                "Müəllifin şəxsi müşahidələri və gündəlik qeydləri.",
                "",
                "İlkin Hüseynli"
        );

        assertThat(topics).containsExactly("ferdi-esse");
    }
}

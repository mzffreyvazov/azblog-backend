package com.azblog.azblog_backend;

import com.azblog.azblog_backend.web.PlaceholderBannerService;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PlaceholderBannerServiceTest {

    @Test
    void autoDiscoversPlaceholderImagesInDeterministicSortedOrder() {
        PlaceholderBannerService service = new PlaceholderBannerService(new PathMatchingResourcePatternResolver());

        assertThat(service.hasPlaceholders()).isTrue();
        assertThat(service.getPlaceholderUrls()).hasSizeGreaterThanOrEqualTo(9);
        assertThat(service.getPlaceholderUrls()).isSorted();
        assertThat(service.getPlaceholderUrls())
                .allSatisfy(url -> assertThat(url).startsWith("/images/placeholders/"));
    }

    @Test
    void assignsBannersDeterministicallyWithEvenSpreadAcrossConsecutiveIds() {
        PlaceholderBannerService service = new PlaceholderBannerService(new PathMatchingResourcePatternResolver());

        // Determinism: repeated calls for the same post ID always return the exact same URL
        for (long id = 1; id <= 30; id++) {
            String first = service.bannerForPost(id);
            String second = service.bannerForPost(id);
            assertThat(first).isNotNull().isEqualTo(second);
        }

        // Distribution: consecutive IDs should cover all discovered images with healthy spread
        Map<String, Integer> counts = new HashMap<>();
        int consecutiveRepeats = 0;
        String prev = null;
        for (long id = 1; id <= 90; id++) {
            String chosen = service.bannerForPost(id);
            counts.merge(chosen, 1, Integer::sum);
            if (chosen.equals(prev)) {
                consecutiveRepeats++;
            }
            prev = chosen;
        }
        assertThat(counts).hasSize(service.getPlaceholderUrls().size());
        assertThat(counts.values()).allSatisfy(count -> assertThat(count).isBetween(2, 20));
        assertThat(consecutiveRepeats).isLessThan(20);
    }

    @Test
    void returnsNullGracefullyWhenNoPlaceholdersExist() {
        PlaceholderBannerService empty = new PlaceholderBannerService(List.of());
        assertThat(empty.hasPlaceholders()).isFalse();
        assertThat(empty.bannerForPost(42L)).isNull();
    }
}

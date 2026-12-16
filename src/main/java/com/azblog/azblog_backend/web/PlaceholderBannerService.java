package com.azblog.azblog_backend.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Auto-discovers custom placeholder banner images under {@code static/images/placeholders/}
 * and deterministically assigns one per post ID using a well-distributed SplitMix64 hash.
 */
@Component("placeholderBanners")
public class PlaceholderBannerService {

    private static final Logger log = LoggerFactory.getLogger(PlaceholderBannerService.class);
    private static final String PLACEHOLDER_LOCATION_PATTERN = "classpath*:static/images/placeholders/*";
    private static final String PUBLIC_PREFIX = "/images/placeholders/";
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(".jpg", ".jpeg", ".png", ".webp");

    private final List<String> placeholderUrls;

    @Autowired
    public PlaceholderBannerService(ResourcePatternResolver resourcePatternResolver) {
        this(discoverPlaceholders(resourcePatternResolver));
    }

    public PlaceholderBannerService(List<String> placeholderUrls) {
        this.placeholderUrls = placeholderUrls == null ? List.of() : List.copyOf(placeholderUrls);
    }

    public boolean hasPlaceholders() {
        return !placeholderUrls.isEmpty();
    }

    public List<String> getPlaceholderUrls() {
        return placeholderUrls;
    }

    /**
     * Deterministically selects a placeholder banner URL for the given {@code postId},
     * or {@code null} if no placeholder images were discovered.
     */
    public String bannerForPost(Long postId) {
        if (placeholderUrls.isEmpty()) {
            return null;
        }
        long x = (postId != null ? postId : 0L) + 0x9E3779B97F4A7C15L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        x = x ^ (x >>> 31);
        int index = Math.floorMod(x, placeholderUrls.size());
        return placeholderUrls.get(index);
    }

    private static List<String> discoverPlaceholders(ResourcePatternResolver resolver) {
        try {
            Resource[] resources = resolver.getResources(PLACEHOLDER_LOCATION_PATTERN);
            Set<String> filenames = new LinkedHashSet<>();
            for (Resource resource : resources) {
                if (resource == null || !resource.isReadable()) {
                    continue;
                }
                String filename = resource.getFilename();
                if (filename != null && hasSupportedExtension(filename)) {
                    filenames.add(filename);
                }
            }
            List<String> sortedUrls = filenames.stream()
                    .sorted(String::compareTo)
                    .map(name -> PUBLIC_PREFIX + name + "?v=2")
                    .toList();
            log.info("Discovered {} placeholder banner images under static/images/placeholders/", sortedUrls.size());
            return sortedUrls;
        } catch (IOException e) {
            log.warn("Could not scan placeholder banner images: {}", e.getMessage());
            return List.of();
        }
    }

    private static boolean hasSupportedExtension(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }
}

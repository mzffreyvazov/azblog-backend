package com.azblog.azblog_backend.blog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Idempotently seeds {@code blogs} from {@code classpath:sources.yaml} on startup.
 */
@Component
public class SourceSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SourceSeeder.class);

    private final BlogRepository blogRepository;

    public SourceSeeder(BlogRepository blogRepository) {
        this.blogRepository = blogRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        ClassPathResource resource = new ClassPathResource("sources.yaml");
        if (!resource.exists()) {
            log.warn("sources.yaml not found on classpath; skipping source seeding");
            return;
        }

        Map<String, Object> root;
        try (var reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            root = new Yaml().load(reader);
        }
        if (root == null) {
            return;
        }

        Object sourcesObj = root.get("sources");
        if (!(sourcesObj instanceof List<?> entries)) {
            return;
        }

        for (Object item : entries) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            upsertSource(map);
        }
    }

    private void upsertSource(Map<?, ?> map) {
        String name = getString(map, "name");
        String baseUrl = getString(map, "base_url", "baseUrl");
        if (name == null || baseUrl == null) {
            log.warn("Skipping incomplete source entry in sources.yaml: {}", map);
            return;
        }

        String feedUrl = getString(map, "feed_url", "feedUrl");
        String author = getString(map, "author");
        IngestMethod ingestMethod = IngestMethod.valueOf(getString(map, "ingest_method", "ingestMethod"));
        HostingMode hostingMode = HostingMode.valueOf(getString(map, "hosting_mode", "hostingMode"));
        ExtractionConfig extractionConfig = parseExtractionConfig(map);

        Blog blog = blogRepository.findByBaseUrl(baseUrl).orElseGet(Blog::new);
        boolean isNew = blog.getId() == null;
        blog.setName(name);
        if (isNew || blog.getSlug() == null || blog.getSlug().isBlank()) {
            blog.setSlug(SlugGenerator.toSlug(name));
        }
        blog.setAuthor(author);
        blog.setBaseUrl(baseUrl);
        blog.setFeedUrl(feedUrl);
        blog.setIngestMethod(ingestMethod);
        blog.setHostingMode(hostingMode);
        blog.setExtractionConfig(extractionConfig);

        blogRepository.save(blog);
        log.info("{} blog source '{}' ({})", isNew ? "Seeded" : "Verified", name, baseUrl);
    }

    private ExtractionConfig parseExtractionConfig(Map<?, ?> map) {
        Object cfgObj = map.containsKey("extraction_config") ? map.get("extraction_config") : map.get("extractionConfig");
        if (!(cfgObj instanceof Map<?, ?> cfgMap)) {
            return null;
        }
        Object patternsObj = cfgMap.containsKey("exclude_url_patterns")
                ? cfgMap.get("exclude_url_patterns")
                : cfgMap.get("excludeUrlPatterns");
        List<String> patterns = new ArrayList<>();
        if (patternsObj instanceof List<?> list) {
            for (Object p : list) {
                if (p != null) {
                    patterns.add(p.toString());
                }
            }
        }
        String contentSelector = getString(cfgMap, "content_selector", "contentSelector");
        String dateSelector = getString(cfgMap, "date_selector", "dateSelector");
        return new ExtractionConfig(patterns, contentSelector, dateSelector);
    }

    private String getString(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null) {
                String str = val.toString().trim();
                if (!str.isEmpty()) {
                    return str;
                }
            }
        }
        return null;
    }
}

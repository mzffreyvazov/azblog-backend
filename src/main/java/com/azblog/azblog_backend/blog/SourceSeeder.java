package com.azblog.azblog_backend.blog;

import com.azblog.azblog_backend.author.AuthorResolutionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Idempotently seeds {@code blogs} from {@code classpath:sources.yaml} on startup.
 */
@Component
@Order(2)
public class SourceSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SourceSeeder.class);

    private final BlogRepository blogRepository;
    private final HostingProperties hostingProperties;
    private final AuthorResolutionService authorResolutionService;

    public SourceSeeder(BlogRepository blogRepository,
                        HostingProperties hostingProperties,
                        AuthorResolutionService authorResolutionService) {
        this.blogRepository = blogRepository;
        this.hostingProperties = hostingProperties;
        this.authorResolutionService = authorResolutionService;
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
        String rawActivityStatus = getString(map, "activity_status", "activityStatus");
        ActivityStatus activityStatus = rawActivityStatus != null
                ? ActivityStatus.valueOf(rawActivityStatus)
                : (hostingMode == HostingMode.ARCHIVED_MIRROR ? ActivityStatus.ARCHIVED_ONLY : ActivityStatus.ACTIVE);
        LocalDate mirrorBeforeDate = getLocalDate(map, hostingProperties.getMirrorBeforeDate(),
                "mirror_before_date", "mirrorBeforeDate");
        boolean requiresTriage = getBoolean(map, false, "requires_triage", "requiresTriage");
        ExtractionConfig extractionConfig = parseExtractionConfig(map);

        Blog blog = blogRepository.findByBaseUrl(baseUrl).orElseGet(Blog::new);
        boolean isNew = blog.getId() == null;
        blog.setName(name);
        if (isNew || blog.getSlug() == null || blog.getSlug().isBlank()) {
            blog.setSlug(SlugGenerator.toSlug(name));
        }
        blog.setAuthor(author);
        blog.setDefaultAuthor(author != null ? authorResolutionService.resolveOrCreate(author) : null);
        blog.setBaseUrl(baseUrl);
        blog.setFeedUrl(feedUrl);
        blog.setIngestMethod(ingestMethod);
        blog.setHostingMode(hostingMode);
        blog.setActivityStatus(activityStatus);
        blog.setMirrorBeforeDate(mirrorBeforeDate);
        blog.setRequiresTriage(requiresTriage);
        blog.setExtractionConfig(extractionConfig);

        blogRepository.save(blog);
        log.info("{} blog source '{}' ({})", isNew ? "Seeded" : "Verified", name, baseUrl);
    }

    private ExtractionConfig parseExtractionConfig(Map<?, ?> map) {
        Object cfgObj = map.containsKey("extraction_config") ? map.get("extraction_config") : map.get("extractionConfig");
        if (!(cfgObj instanceof Map<?, ?> cfgMap)) {
            return null;
        }
        List<String> excludePatterns = getStringList(cfgMap, "exclude_url_patterns", "excludeUrlPatterns");
        List<String> includePatterns = getStringList(cfgMap, "include_url_patterns", "includeUrlPatterns");
        String contentSelector = getString(cfgMap, "content_selector", "contentSelector");
        String dateSelector = getString(cfgMap, "date_selector", "dateSelector");
        String waybackTo = getString(cfgMap, "wayback_to", "waybackTo");

        ExtractionConfig config = new ExtractionConfig(excludePatterns, contentSelector, dateSelector);
        config.setIncludeUrlPatterns(includePatterns);
        config.setWaybackTo(waybackTo);
        config.setArchiveBackfill(getBoolean(cfgMap, false, "archive_backfill", "archiveBackfill"));

        Object limitsObj = cfgMap.containsKey("pattern_limits") ? cfgMap.get("pattern_limits") : cfgMap.get("patternLimits");
        if (limitsObj instanceof Map<?, ?> limitsMap) {
            java.util.Map<String, Integer> parsedLimits = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> e : limitsMap.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    parsedLimits.put(e.getKey().toString(), Integer.parseInt(e.getValue().toString().trim()));
                }
            }
            config.setPatternLimits(parsedLimits);
        }
        return config;
    }

    private List<String> getStringList(Map<?, ?> map, String... keys) {
        List<String> result = new ArrayList<>();
        for (String key : keys) {
            Object obj = map.get(key);
            if (obj instanceof List<?> list) {
                for (Object item : list) {
                    if (item != null) {
                        result.add(item.toString());
                    }
                }
                break;
            }
        }
        return result;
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

    private boolean getBoolean(Map<?, ?> map, boolean defaultValue, String... keys) {
        for (String key : keys) {
            Object val = map.get(key);
            if (val instanceof Boolean bool) {
                return bool;
            }
            if (val != null) {
                return Boolean.parseBoolean(val.toString().trim());
            }
        }
        return defaultValue;
    }

    private LocalDate getLocalDate(Map<?, ?> map, LocalDate defaultValue, String... keys) {
        for (String key : keys) {
            Object val = map.get(key);
            if (val instanceof LocalDate localDate) {
                return localDate;
            }
            if (val instanceof Date date) {
                return date.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
            }
            if (val != null) {
                String str = val.toString().trim();
                if (!str.isEmpty()) {
                    return LocalDate.parse(str);
                }
            }
        }
        return defaultValue;
    }
}

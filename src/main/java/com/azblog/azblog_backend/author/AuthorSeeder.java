package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.blog.SlugGenerator;
import com.azblog.azblog_backend.ingestion.UrlNormalizer;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Idempotently seeds canonical {@code authors} metadata, aliases, and public external links
 * from {@code classpath:authors.yaml}.
 */
@Component
@Order(1)
public class AuthorSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthorSeeder.class);

    private final AuthorRepository authorRepository;

    public AuthorSeeder(AuthorRepository authorRepository) {
        this.authorRepository = authorRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        ClassPathResource resource = new ClassPathResource("authors.yaml");
        if (!resource.exists()) {
            log.warn("authors.yaml not found on classpath; skipping author seeding");
            return;
        }

        Map<String, Object> root;
        try (var reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            root = new Yaml().load(reader);
        }
        if (root == null || !(root.get("authors") instanceof List<?> entries)) {
            return;
        }

        for (Object item : entries) {
            if (item instanceof Map<?, ?> map) {
                upsertAuthor(map);
            }
        }
    }

    private void upsertAuthor(Map<?, ?> map) {
        String displayName = getString(map, "display_name", "displayName");
        if (displayName == null) {
            return;
        }
        String slug = getString(map, "slug");
        if (slug == null) {
            slug = SlugGenerator.toSlug(displayName);
        }

        Author author = authorRepository.findBySlug(slug).orElseGet(Author::new);
        boolean isNew = author.getId() == null;
        author.setDisplayName(displayName);
        if (isNew || author.getSlug() == null || author.getSlug().isBlank()) {
            author.setSlug(slug);
        }

        Set<String> mergedAliases = new LinkedHashSet<>(author.getAliasList());
        Object aliasesObj = map.get("aliases");
        if (aliasesObj instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !item.toString().isBlank()) {
                    mergedAliases.add(item.toString().trim());
                }
            }
        }
        author.setAliases(mergedAliases.toArray(String[]::new));

        String bio = getString(map, "bio");
        if (bio != null && (author.getBio() == null || author.getBio().isBlank())) {
            author.setBio(bio);
        }
        String avatarUrl = getString(map, "avatar_url", "avatarUrl");
        if (avatarUrl != null && (author.getAvatarUrl() == null || author.getAvatarUrl().isBlank())) {
            if (UrlNormalizer.isHttpUrl(avatarUrl) || UrlNormalizer.isSafeLocalPath(avatarUrl)) {
                author.setAvatarUrl(avatarUrl);
            } else {
                log.warn("Ignoring unsafe avatarUrl '{}' for author '{}'", avatarUrl, slug);
            }
        }

        Object extObj = map.containsKey("external_links") ? map.get("external_links") : map.get("externalLinks");
        if (extObj instanceof Map<?, ?> extMap) {
            Map<String, String> mergedLinks = new LinkedHashMap<>(author.getExternalLinks());
            for (Map.Entry<?, ?> entry : extMap.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    String k = entry.getKey().toString().trim();
                    String v = entry.getValue().toString().trim();
                    if (!k.isEmpty() && !v.isEmpty()) {
                        if (UrlNormalizer.isHttpUrl(v)) {
                            mergedLinks.putIfAbsent(k, v);
                        } else {
                            log.warn("Ignoring unsafe external link '{}' -> '{}' for author '{}'", k, v, slug);
                        }
                    }
                }
            }
            author.setExternalLinks(mergedLinks);
        }

        authorRepository.save(author);
        log.info("{} canonical author '{}' ({})", isNew ? "Seeded" : "Verified", displayName, slug);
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

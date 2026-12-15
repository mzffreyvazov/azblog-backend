package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.SlugGenerator;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.topic.TopicClassifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves raw author strings and cross-domain spelling/transliteration variants
 * into unified {@link Author} records.
 */
@Service
public class AuthorResolutionService {

    private final AuthorRepository authorRepository;
    private final ContentExtractor contentExtractor;

    public AuthorResolutionService(AuthorRepository authorRepository,
                                   ContentExtractor contentExtractor) {
        this.authorRepository = authorRepository;
        this.contentExtractor = contentExtractor;
    }

    @Transactional
    public Author resolveOrCreate(String rawName) {
        String normalized = contentExtractor.normalizeAuthor(rawName);
        if (normalized.isBlank() || contentExtractor.isGenericAuthor(normalized)) {
            return null;
        }

        String candidateSlug = SlugGenerator.toSlug(normalized);
        Optional<Author> bySlug = authorRepository.findBySlug(candidateSlug);
        if (bySlug.isPresent()) {
            return ensureAlias(bySlug.get(), normalized);
        }

        Optional<Author> matched = findMatchingAuthor(normalized, authorRepository.findAllByOrderByDisplayNameAsc());
        if (matched.isPresent()) {
            return ensureAlias(matched.get(), normalized);
        }

        Author created = new Author();
        created.setDisplayName(normalized);
        created.setSlug(generateUniqueSlug(candidateSlug));
        created.setAliases(new String[0]);
        created.setOutreachStatus(OutreachStatus.NOT_CONTACTED);
        return authorRepository.save(created);
    }

    @Transactional
    public Author resolveForPost(String rawPostAuthor, Blog blog) {
        String blogAuthor = blog != null ? blog.getAuthor() : null;
        Author managedDefaultAuthor = resolveManagedDefaultAuthor(blog);
        String canonical = contentExtractor.resolveCanonicalAuthor(rawPostAuthor, blogAuthor);
        if (canonical.isBlank() || contentExtractor.isGenericAuthor(canonical)) {
            return managedDefaultAuthor;
        }
        if (managedDefaultAuthor != null && matchesAuthor(canonical, managedDefaultAuthor)) {
            return ensureAlias(managedDefaultAuthor, canonical);
        }
        return resolveOrCreate(canonical);
    }

    private Author resolveManagedDefaultAuthor(Blog blog) {
        if (blog == null || blog.getDefaultAuthor() == null) {
            return null;
        }
        Long id = blog.getDefaultAuthor().getId();
        if (id == null) {
            return blog.getDefaultAuthor();
        }
        return authorRepository.findById(id).orElse(null);
    }

    @Transactional(readOnly = true)
    public Optional<Author> findBySlugOrNameOrAlias(String filter) {
        if (filter == null || filter.isBlank()) {
            return Optional.empty();
        }
        String trimmed = filter.trim();
        Optional<Author> bySlug = authorRepository.findBySlug(trimmed.toLowerCase());
        if (bySlug.isPresent()) {
            return bySlug;
        }
        return findMatchingAuthor(trimmed, authorRepository.findAllByOrderByDisplayNameAsc());
    }

    private Optional<Author> findMatchingAuthor(String candidate, List<Author> existingAuthors) {
        String normCandidate = TopicClassifier.azNormalize(candidate).trim();
        String keyCandidate = contentExtractor.authorMatchKey(candidate);
        boolean multiWordCandidate = hasMultipleWords(candidate);

        for (Author author : existingAuthors) {
            if (matchesCandidate(normCandidate, keyCandidate, multiWordCandidate, author)) {
                return Optional.of(author);
            }
        }
        return Optional.empty();
    }

    private boolean matchesAuthor(String candidate, Author author) {
        return matchesCandidate(
                TopicClassifier.azNormalize(candidate).trim(),
                contentExtractor.authorMatchKey(candidate),
                hasMultipleWords(candidate),
                author
        );
    }

    private boolean matchesCandidate(String normCandidate,
                                     String keyCandidate,
                                     boolean multiWordCandidate,
                                     Author author) {
        if (normCandidate.isEmpty()) {
            return false;
        }
        String normDisplay = TopicClassifier.azNormalize(author.getDisplayName()).trim();
        if (normCandidate.equals(normDisplay)) {
            return true;
        }
        if (multiWordCandidate && hasMultipleWords(author.getDisplayName())) {
            String keyDisplay = contentExtractor.authorMatchKey(author.getDisplayName());
            if (!keyCandidate.isEmpty() && keyCandidate.equals(keyDisplay)) {
                return true;
            }
        }
        for (String alias : author.getAliasList()) {
            if (alias == null || alias.isBlank()) {
                continue;
            }
            String normAlias = TopicClassifier.azNormalize(alias).trim();
            if (normCandidate.equals(normAlias)) {
                return true;
            }
            if (multiWordCandidate && hasMultipleWords(alias)) {
                String keyAlias = contentExtractor.authorMatchKey(alias);
                if (!keyCandidate.isEmpty() && keyCandidate.equals(keyAlias)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Author ensureAlias(Author author, String variant) {
        if (variant == null || variant.isBlank()) {
            return author;
        }
        String trimmed = variant.trim();
        if (trimmed.equalsIgnoreCase(author.getDisplayName().trim())) {
            return author;
        }
        for (String existing : author.getAliasList()) {
            if (existing != null && existing.trim().equalsIgnoreCase(trimmed)) {
                return author;
            }
        }
        Set<String> updated = new LinkedHashSet<>(author.getAliasList());
        updated.add(trimmed);
        author.setAliases(updated.toArray(String[]::new));
        return authorRepository.save(author);
    }

    private boolean hasMultipleWords(String value) {
        return value != null && value.trim().indexOf(' ') >= 0;
    }

    private String generateUniqueSlug(String baseSlug) {
        String base = (baseSlug == null || baseSlug.isBlank()) ? "muellif" : baseSlug;
        String candidate = base;
        int counter = 2;
        while (authorRepository.existsBySlug(candidate)) {
            candidate = base + "-" + counter;
            counter++;
        }
        return candidate;
    }
}

package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthorResolutionAndProfileTest {

    @Test
    void resolvesCrossDomainVariantsAndExcludesGenericBriadmin() {
        List<Author> store = new ArrayList<>();
        AtomicLong seq = new AtomicLong(1);
        AuthorRepository repo = createInMemoryAuthorRepo(store, seq);
        ContentExtractor extractor = new ContentExtractor();
        AuthorResolutionService service = new AuthorResolutionService(repo, extractor);

        // Seed canonical Elçin İmanov with aliases
        Author elcin = new Author();
        elcin.setDisplayName("Elçin İmanov");
        elcin.setSlug("elcin-imanov");
        elcin.setAliases(new String[]{"Elcin Imanov", "Elchin Imanov", "doktormann", "yaram-az"});
        repo.save(elcin);

        Author resolvedFromBlogspot = service.resolveOrCreate("Elchin Imanov");
        Author resolvedFromWordpress = service.resolveOrCreate("doktormann");
        assertThat(resolvedFromBlogspot).isNotNull();
        assertThat(resolvedFromWordpress).isNotNull();
        assertThat(resolvedFromBlogspot.getId()).isEqualTo(elcin.getId());
        assertThat(resolvedFromWordpress.getId()).isEqualTo(elcin.getId());

        // Phonetic match across Rasional + BRI for İlkin Hüseynli
        Author ilkin1 = service.resolveOrCreate("İlkin Hüseynli");
        Author ilkin2 = service.resolveOrCreate("Ilkin Huseynli");
        assertThat(ilkin1).isNotNull();
        assertThat(ilkin2).isNotNull();
        assertThat(ilkin2.getId()).isEqualTo(ilkin1.getId());
        assertThat(ilkin2.getAliasList()).contains("Ilkin Huseynli");

        // Generic username 'briadmin' should not create an Author entity
        Blog bri = new Blog();
        bri.setName("Baku Research Institute");
        assertThat(service.resolveForPost("briadmin", bri)).isNull();
    }

    private AuthorRepository createInMemoryAuthorRepo(List<Author> store, AtomicLong seq) {
        AuthorRepository repo = mock(AuthorRepository.class);
        when(repo.save(any(Author.class))).thenAnswer(inv -> {
            Author author = inv.getArgument(0);
            if (author.getId() == null) {
                author.setId(seq.getAndIncrement());
                store.add(author);
            }
            return author;
        });
        when(repo.findBySlug(anyString())).thenAnswer(inv -> {
            String slug = inv.getArgument(0);
            return store.stream().filter(a -> slug.equals(a.getSlug())).findFirst();
        });
        when(repo.existsBySlug(anyString())).thenAnswer(inv -> {
            String slug = inv.getArgument(0);
            return store.stream().anyMatch(a -> slug.equals(a.getSlug()));
        });
        when(repo.findAllByOrderByDisplayNameAsc()).thenAnswer(inv -> List.copyOf(store));
        return repo;
    }
}

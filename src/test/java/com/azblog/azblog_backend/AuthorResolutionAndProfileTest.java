package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorRepository;
import com.azblog.azblog_backend.author.AuthorResolutionService;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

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

    @SuppressWarnings("unchecked")
    private AuthorRepository createInMemoryAuthorRepo(List<Author> store, AtomicLong seq) {
        return (AuthorRepository) Proxy.newProxyInstance(
                AuthorRepository.class.getClassLoader(),
                new Class<?>[]{AuthorRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        Author author = (Author) args[0];
                        if (author.getId() == null) {
                            setId(author, seq.getAndIncrement());
                            store.add(author);
                        }
                        yield author;
                    }
                    case "findBySlug" -> {
                        String slug = (String) args[0];
                        yield store.stream().filter(a -> slug.equals(a.getSlug())).findFirst();
                    }
                    case "existsBySlug" -> {
                        String slug = (String) args[0];
                        yield store.stream().anyMatch(a -> slug.equals(a.getSlug()));
                    }
                    case "findAllByOrderByDisplayNameAsc" -> List.copyOf(store);
                    default -> Optional.empty();
                }
        );
    }

    private void setId(Author author, Long id) throws Exception {
        Field field = Author.class.getDeclaredField("id");
        field.setAccessible(true);
        field.set(author, id);
    }
}

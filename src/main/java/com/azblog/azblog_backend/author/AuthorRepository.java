package com.azblog.azblog_backend.author;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AuthorRepository extends JpaRepository<Author, Long> {

    Optional<Author> findBySlug(String slug);

    boolean existsBySlug(String slug);

    List<Author> findAllByOrderByDisplayNameAsc();

    @Query(value = """
            SELECT a.id, COUNT(p.id) AS post_count
            FROM authors a
            JOIN posts p ON p.author_id = a.id
            WHERE p.curation_status IN (:statuses)
            GROUP BY a.id, a.display_name
            ORDER BY COUNT(p.id) DESC, a.display_name ASC
            """, nativeQuery = true)
    List<Object[]> findPublicAuthorIdsWithCounts(@Param("statuses") Collection<String> statuses);

    @Query(value = """
            SELECT DISTINCT a.id, b.name, b.slug
            FROM authors a
            JOIN posts p ON p.author_id = a.id
            JOIN blogs b ON b.id = p.blog_id
            WHERE p.curation_status IN (:statuses)
            ORDER BY b.name ASC
            """, nativeQuery = true)
    List<Object[]> findPublicAuthorBlogPairs(@Param("statuses") Collection<String> statuses);
}

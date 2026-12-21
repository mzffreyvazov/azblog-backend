package com.azblog.azblog_backend.post;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PostRepository extends JpaRepository<Post, Long> {

    boolean existsByCanonicalUrl(String canonicalUrl);

    boolean existsBySlug(String slug);

    @Query("SELECT p FROM Post p JOIN FETCH p.blog b LEFT JOIN FETCH p.authorEntity a WHERE p.blog.id = :blogId ORDER BY COALESCE(p.publishedAt, p.createdAt) DESC")
    List<Post> findByBlogId(@Param("blogId") Long blogId);

    @Query("""
            SELECT p FROM Post p
            JOIN FETCH p.blog b
            LEFT JOIN FETCH p.authorEntity a
            WHERE p.id = :id
            """)
    Optional<Post> findByIdWithBlog(@Param("id") Long id);

    @Query("""
            SELECT p FROM Post p
            JOIN FETCH p.blog b
            LEFT JOIN FETCH p.authorEntity a
            WHERE p.id IN :ids
            """)
    List<Post> findAllByIdInWithBlog(@Param("ids") Collection<Long> ids);

    @Query("""
            SELECT p.id FROM Post p
            WHERE p.authorEntity IS NULL AND p.id > :afterId
            ORDER BY p.id ASC
            """)
    List<Long> findIdsWithoutAuthorAfter(@Param("afterId") Long afterId, Pageable pageable);

    @Query("""
            SELECT p.id FROM Post p
            WHERE p.id > :afterId
              AND NOT EXISTS (SELECT 1 FROM PostTopic pt WHERE pt.post.id = p.id)
            ORDER BY p.id ASC
            """)
    List<Long> findIdsWithoutTopicsAfter(@Param("afterId") Long afterId, Pageable pageable);

    @Query("""
            SELECT COUNT(p) FROM Post p
            JOIN p.blog b
            LEFT JOIN p.authorEntity a
            WHERE p.curationStatus = :status
              AND LOWER(COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name)) = LOWER(:author)
            """)
    long countByCurationStatusAndEffectiveAuthor(@Param("status") CurationStatus status,
                                                 @Param("author") String author);

    @Query("""
            SELECT COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name), COUNT(p)
            FROM Post p
            JOIN p.blog b
            LEFT JOIN p.authorEntity a
            WHERE p.curationStatus = :status
            GROUP BY COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name)
            ORDER BY COUNT(p) DESC, COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name) ASC
            """)
    List<Object[]> findDistinctAuthorsWithCountsByStatus(@Param("status") CurationStatus status);

    @Query("""
            SELECT b.id, COUNT(p)
            FROM Post p
            JOIN p.blog b
            WHERE p.curationStatus IN :statuses
            GROUP BY b.id
            """)
    List<Object[]> countPublicPostsByBlog(@Param("statuses") Collection<CurationStatus> statuses);

    @Query("""
            SELECT b.id, COUNT(p)
            FROM Post p
            JOIN p.blog b
            GROUP BY b.id
            """)
    List<Object[]> countAllPostsByBlog();

    @Query("SELECT p FROM Post p JOIN FETCH p.blog b LEFT JOIN FETCH p.authorEntity a")
    List<Post> findAllWithBlog();

    @Query("""
            SELECT MIN(COALESCE(p.publishedAt, p.createdAt)), MAX(COALESCE(p.publishedAt, p.createdAt)), COUNT(p)
            FROM Post p
            WHERE p.authorEntity.id = :authorId
              AND p.curationStatus IN :statuses
            """)
    List<Object[]> findPublicStatsForAuthor(@Param("authorId") Long authorId,
                                            @Param("statuses") Collection<CurationStatus> statuses);

    @Query("""
            SELECT b.id, COUNT(p)
            FROM Post p
            JOIN p.blog b
            WHERE p.authorEntity.id = :authorId
              AND p.curationStatus IN :statuses
            GROUP BY b.id
            ORDER BY COUNT(p) DESC, b.name ASC
            """)
    List<Object[]> findPublicSourceCountsForAuthor(@Param("authorId") Long authorId,
                                                   @Param("statuses") Collection<CurationStatus> statuses);

    @Query("""
            SELECT p.id FROM Post p
            WHERE p.curationStatus = :status
            ORDER BY p.flaggedForReview DESC, COALESCE(p.publishedAt, p.createdAt) DESC, p.id DESC
            """)
    List<Long> findTriagePostIdsByStatus(@Param("status") CurationStatus status, Pageable pageable);

    @Query("""
            SELECT p.id FROM Post p
            JOIN p.blog b
            LEFT JOIN p.authorEntity a
            WHERE p.curationStatus = :status
              AND LOWER(COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name)) = LOWER(:author)
            ORDER BY p.flaggedForReview DESC, COALESCE(p.publishedAt, p.createdAt) DESC, p.id DESC
            """)
    List<Long> findTriagePostIdsByStatusAndEffectiveAuthor(@Param("status") CurationStatus status,
                                                           @Param("author") String author,
                                                           Pageable pageable);

    @Query("""
            SELECT p.id FROM Post p
            WHERE p.curationStatus = :status
              AND EXISTS (SELECT 1 FROM ArchivedBody ab WHERE ab.postId = p.id)
            ORDER BY p.flaggedForReview DESC, COALESCE(p.publishedAt, p.createdAt) DESC, p.id DESC
            """)
    List<Long> findReadableTriagePostIdsByStatus(@Param("status") CurationStatus status);

    @Query("""
            SELECT p.id FROM Post p
            JOIN p.blog b
            LEFT JOIN p.authorEntity a
            WHERE p.curationStatus = :status
              AND LOWER(COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name)) = LOWER(:author)
              AND EXISTS (SELECT 1 FROM ArchivedBody ab WHERE ab.postId = p.id)
            ORDER BY p.flaggedForReview DESC, COALESCE(p.publishedAt, p.createdAt) DESC, p.id DESC
            """)
    List<Long> findReadableTriagePostIdsByStatusAndEffectiveAuthor(@Param("status") CurationStatus status,
                                                                   @Param("author") String author);

    @Query("SELECT p.curationStatus, COUNT(p) FROM Post p GROUP BY p.curationStatus")
    List<Object[]> countGroupedByCurationStatus();

    @Query("""
            SELECT p.curationStatus, COUNT(p) FROM Post p
            JOIN p.blog b
            LEFT JOIN p.authorEntity a
            WHERE LOWER(COALESCE(a.displayName, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name)) = LOWER(:author)
            GROUP BY p.curationStatus
            """)
    List<Object[]> countGroupedByCurationStatusAndEffectiveAuthor(@Param("author") String author);

    long countByCurationStatus(CurationStatus status);
}

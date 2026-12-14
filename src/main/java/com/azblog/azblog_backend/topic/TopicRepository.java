package com.azblog.azblog_backend.topic;

import com.azblog.azblog_backend.post.CurationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TopicRepository extends JpaRepository<Topic, Long> {

    List<Topic> findAllByOrderByDisplayOrderAsc();

    Optional<Topic> findBySlug(String slug);

    List<Topic> findBySlugIn(Collection<String> slugs);

    @Query("""
            SELECT t, COUNT(DISTINCT pt.post.id)
            FROM PostTopic pt
            JOIN pt.topic t
            JOIN pt.post p
            WHERE p.curationStatus IN :statuses
            GROUP BY t.id, t.slug, t.nameAz, t.description, t.displayOrder
            ORDER BY t.displayOrder ASC
            """)
    List<Object[]> findPublicTopicCounts(@Param("statuses") Collection<CurationStatus> statuses);

    @Query("""
            SELECT t, COUNT(DISTINCT pt.post.id)
            FROM PostTopic pt
            JOIN pt.topic t
            JOIN pt.post p
            WHERE p.curationStatus IN :statuses
              AND p.authorEntity.id = :authorId
            GROUP BY t.id, t.slug, t.nameAz, t.description, t.displayOrder
            ORDER BY t.displayOrder ASC
            """)
    List<Object[]> findPublicTopicCountsForAuthor(@Param("statuses") Collection<CurationStatus> statuses,
                                                  @Param("authorId") Long authorId);
}

package com.azblog.azblog_backend.topic;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface PostTopicRepository extends JpaRepository<PostTopic, PostTopicId> {

    @Query("""
            SELECT pt FROM PostTopic pt
            JOIN FETCH pt.topic t
            WHERE pt.post.id IN :postIds
            ORDER BY t.displayOrder ASC
            """)
    List<PostTopic> findByPostIdInWithTopic(@Param("postIds") Collection<Long> postIds);

    @Query("""
            SELECT pt FROM PostTopic pt
            JOIN FETCH pt.topic t
            WHERE pt.post.id = :postId
            ORDER BY t.displayOrder ASC
            """)
    List<PostTopic> findByPostIdWithTopic(@Param("postId") Long postId);

    boolean existsByPostId(Long postId);

    boolean existsByPostIdAndSource(Long postId, TopicAssignmentSource source);

    @Modifying
    @Query("DELETE FROM PostTopic pt WHERE pt.post.id = :postId")
    void deleteByPostId(@Param("postId") Long postId);

    @Modifying
    @Query("DELETE FROM PostTopic pt WHERE pt.post.id = :postId AND pt.source = :source")
    void deleteByPostIdAndSource(@Param("postId") Long postId, @Param("source") TopicAssignmentSource source);

    @Query("SELECT DISTINCT pt.post.id FROM PostTopic pt")
    Set<Long> findAllAssignedPostIds();
}

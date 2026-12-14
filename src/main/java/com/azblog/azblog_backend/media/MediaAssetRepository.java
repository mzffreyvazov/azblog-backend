package com.azblog.azblog_backend.media;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface MediaAssetRepository extends JpaRepository<MediaAsset, Long> {

    List<MediaAsset> findByPostId(Long postId);

    Optional<MediaAsset> findByPostIdAndOriginalUrl(Long postId, String originalUrl);

    Optional<MediaAsset> findFirstByOriginalUrlAndStatus(String originalUrl, MediaStatus status);

    @Query("SELECT DISTINCT m.post.id FROM MediaAsset m WHERE m.post.blog.id = :blogId")
    Set<Long> findPostIdsWithMediaByBlogId(@Param("blogId") Long blogId);

    @Query("SELECT DISTINCT m.post.id FROM MediaAsset m WHERE m.post.blog.id = :blogId AND m.status = com.azblog.azblog_backend.media.MediaStatus.FAILED")
    Set<Long> findPostIdsWithFailedMediaByBlogId(@Param("blogId") Long blogId);

    long countByStatus(MediaStatus status);
}

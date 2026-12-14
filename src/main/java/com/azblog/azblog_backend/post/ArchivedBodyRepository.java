package com.azblog.azblog_backend.post;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Set;

public interface ArchivedBodyRepository extends JpaRepository<ArchivedBody, Long> {

    @Query("SELECT ab.postId FROM ArchivedBody ab WHERE ab.postId IN :postIds")
    Set<Long> findPostIdsWithBody(@Param("postIds") Collection<Long> postIds);
}

package com.azblog.azblog_backend.blog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BlogRepository extends JpaRepository<Blog, Long> {

    Optional<Blog> findByBaseUrl(String baseUrl);

    Optional<Blog> findBySlug(String slug);

    List<Blog> findAllByOrderByNameAsc();
}

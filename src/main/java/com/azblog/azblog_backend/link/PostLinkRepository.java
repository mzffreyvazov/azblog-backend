package com.azblog.azblog_backend.link;

import com.azblog.azblog_backend.post.FeedQueryRepository;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** JDBC access to {@code post_links}. */
@Repository
public class PostLinkRepository {

    private static final String PUBLIC = "('PUBLISHED', 'FEATURED')";

    private final NamedParameterJdbcTemplate jdbc;

    public PostLinkRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Candidate link target: any non-rejected post, with whether it is readable on azblog. */
    public record PostTarget(long id, String canonicalUrl, String waybackUrl) {
    }

    public record BlogTarget(long id, String baseUrl, String slug) {
    }

    public List<PostTarget> findAllLinkablePosts() {
        return jdbc.query("SELECT id, canonical_url, wayback_url FROM posts WHERE curation_status <> 'REJECTED'",
                (rs, i) -> new PostTarget(rs.getLong(1), rs.getString(2), rs.getString(3)));
    }

    public List<BlogTarget> findAllBlogTargets() {
        return jdbc.query("SELECT id, base_url, slug FROM blogs",
                (rs, i) -> new BlogTarget(rs.getLong(1), rs.getString(2), rs.getString(3)));
    }

    public List<Long> findPostIdsWithArchivedBody() {
        return jdbc.getJdbcTemplate().queryForList("SELECT post_id FROM archived_bodies ORDER BY post_id", Long.class);
    }

    /** One link found in a post body, already resolved against the internal index. */
    public record ResolvedLink(String originalUrl, String normalizedUrl, Long targetPostId, Long targetBlogId) {
    }

    private static final String UPSERT_LINK_SQL = """
            INSERT INTO post_links (source_post_id, original_url, normalized_url, target_post_id, target_blog_id, link_status)
            VALUES (:src, :orig, :norm, :tp, :tb, :status)
            ON CONFLICT (source_post_id, normalized_url) DO UPDATE SET
                original_url = EXCLUDED.original_url,
                target_post_id = EXCLUDED.target_post_id,
                target_blog_id = EXCLUDED.target_blog_id,
                link_status = CASE
                    WHEN EXCLUDED.target_post_id IS NOT NULL OR EXCLUDED.target_blog_id IS NOT NULL THEN 'INTERNAL'
                    WHEN post_links.link_status = 'INTERNAL' THEN 'UNCHECKED'
                    ELSE post_links.link_status END
            """;

    /**
     * Replaces the link set of a post. Existing probe results (status, wayback_url) are preserved for
     * URLs that remain; rows for URLs no longer in the body are deleted.
     */
    @Transactional
    public void replaceLinks(long sourcePostId, List<ResolvedLink> links) {
        if (links == null || links.isEmpty()) {
            jdbc.update("DELETE FROM post_links WHERE source_post_id = :src", Map.of("src", sourcePostId));
            return;
        }
        Set<String> keep = new java.util.HashSet<>(links.size() * 2);
        SqlParameterSource[] batchParams = new SqlParameterSource[links.size()];
        for (int i = 0; i < links.size(); i++) {
            ResolvedLink l = links.get(i);
            keep.add(l.normalizedUrl());
            boolean internal = l.targetPostId() != null || l.targetBlogId() != null;
            batchParams[i] = new MapSqlParameterSource()
                    .addValue("src", sourcePostId)
                    .addValue("orig", l.originalUrl())
                    .addValue("norm", l.normalizedUrl())
                    .addValue("tp", l.targetPostId())
                    .addValue("tb", l.targetBlogId())
                    .addValue("status", internal ? "INTERNAL" : "UNCHECKED");
        }
        jdbc.batchUpdate(UPSERT_LINK_SQL, batchParams);
        jdbc.update("DELETE FROM post_links WHERE source_post_id = :src AND normalized_url NOT IN (:keep)",
                new MapSqlParameterSource("src", sourcePostId).addValue("keep", keep));
    }

    /** Render-time view of one stored link. {@code targetReadable} is true if the target is public and mirrored. */
    public record LinkView(String normalizedUrl, String originalUrl, Long targetPostId, boolean targetReadable,
                           String targetBlogSlug, String status, String waybackUrl) {
    }

    public List<LinkView> findLinkViews(long sourcePostId) {
        return jdbc.query("""
                SELECT pl.normalized_url, pl.original_url, pl.target_post_id,
                       (tp.id IS NOT NULL AND tp.curation_status IN %s AND %s) AS target_readable,
                       tb.slug AS blog_slug, pl.link_status, pl.wayback_url
                FROM post_links pl
                LEFT JOIN posts tp ON tp.id = pl.target_post_id
                LEFT JOIN blogs b ON b.id = tp.blog_id
                LEFT JOIN archived_bodies ab ON ab.post_id = tp.id
                LEFT JOIN blogs tb ON tb.id = pl.target_blog_id
                WHERE pl.source_post_id = :src
                """.formatted(PUBLIC, mirroredFor("tp")),
                Map.of("src", sourcePostId),
                (rs, i) -> new LinkView(rs.getString(1), rs.getString(2),
                        (Long) rs.getObject(3), rs.getBoolean(4), rs.getString(5), rs.getString(6), rs.getString(7)));
    }

    private static String mirroredFor(String alias) {
        return FeedQueryRepository.IS_MIRRORED_SQL.replace("p.", alias + ".");
    }

    public record Backlink(long postId, String title, String blogName, String author) {
    }

    /** Distinct public posts citing the given post. */
    public List<Backlink> findBacklinks(long targetPostId, int limit) {
        return jdbc.query("""
                SELECT DISTINCT ON (sp.id) sp.id, sp.title, sb.name,
                       COALESCE(NULLIF(TRIM(sp.author), ''), NULLIF(TRIM(sb.author), ''), sb.name) AS author
                FROM post_links pl
                JOIN posts sp ON sp.id = pl.source_post_id
                JOIN blogs sb ON sb.id = sp.blog_id
                WHERE pl.target_post_id = :t AND sp.id <> :t AND sp.curation_status IN %s
                ORDER BY sp.id DESC
                LIMIT :lim
                """.formatted(PUBLIC),
                new MapSqlParameterSource("t", targetPostId).addValue("lim", limit),
                (rs, i) -> new Backlink(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
    }

    /** Unchecked or stale external URLs, one row per distinct normalized URL. */
    public record PendingUrl(String normalizedUrl, String url, OffsetDateTime earliestPublished) {
    }

    public List<PendingUrl> findPendingExternal(int limit, Instant staleBefore) {
        return jdbc.query("""
                SELECT pl.normalized_url, MIN(pl.original_url) AS url, MIN(p.published_at) AS earliest
                FROM post_links pl
                JOIN posts p ON p.id = pl.source_post_id
                WHERE pl.target_post_id IS NULL AND pl.target_blog_id IS NULL
                GROUP BY pl.normalized_url
                HAVING bool_and(pl.checked_at IS NULL OR pl.checked_at < :stale)
                ORDER BY pl.normalized_url
                LIMIT :lim
                """,
                new MapSqlParameterSource("stale", Timestamp.from(staleBefore)).addValue("lim", limit),
                (rs, i) -> new PendingUrl(rs.getString(1), rs.getString(2),
                        rs.getObject(3, OffsetDateTime.class)));
    }

    public void saveCheckResult(String normalizedUrl, String status, Integer httpStatus, String waybackUrl) {
        jdbc.update("""
                UPDATE post_links SET link_status = :status, http_status = :http, wayback_url = :wb, checked_at = NOW()
                WHERE normalized_url = :norm AND target_post_id IS NULL AND target_blog_id IS NULL
                """, new MapSqlParameterSource()
                .addValue("status", status)
                .addValue("http", httpStatus)
                .addValue("wb", waybackUrl)
                .addValue("norm", normalizedUrl));
    }

    public void upgradeToInternal(String normalizedUrl, Long targetPostId, Long targetBlogId, Integer httpStatus) {
        jdbc.update("""
                UPDATE post_links
                SET target_post_id = :tp,
                    target_blog_id = :tb,
                    link_status = 'INTERNAL',
                    http_status = :http,
                    wayback_url = NULL,
                    checked_at = NOW()
                WHERE normalized_url = :norm
                  AND target_post_id IS NULL
                  AND target_blog_id IS NULL
                  AND (:tp IS NULL OR source_post_id <> :tp)
                """, new MapSqlParameterSource()
                .addValue("tp", targetPostId)
                .addValue("tb", targetBlogId)
                .addValue("http", httpStatus)
                .addValue("norm", normalizedUrl));
    }
}

package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.topic.TopicClassifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Executes filtered, relevance-ranked, and paginated public feed queries using PostgreSQL
 * {@code pg_trgm}, weighted {@code tsvector} full-text search, and {@code az_normalize}.
 */
@Repository
public class FeedQueryRepository {

    private static final String IS_MIRRORED_SQL = """
            (b.hosting_mode = 'ARCHIVED_MIRROR'
             OR (ab.post_id IS NOT NULL AND (
                 p.wayback_url IS NOT NULL
                 OR (p.published_at IS NOT NULL AND (p.published_at AT TIME ZONE 'UTC')::date < b.mirror_before_date)
             )))
            """;

    private static final String EFFECTIVE_AUTHOR_SQL =
            "COALESCE(a.display_name, NULLIF(TRIM(p.author), ''), NULLIF(TRIM(b.author), ''), b.name)";

    private static final String FTS_DOCUMENT_SQL = """
            (setweight(to_tsvector('simple', az_normalize(p.title)), 'A')
             || setweight(to_tsvector('simple', az_normalize(COALESCE(p.excerpt, ''))), 'B')
             || setweight(to_tsvector('simple', az_normalize(left(COALESCE(p.raw_text, ''), 100000))), 'C'))
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final FeedRankingService rankingService;

    /** Upper bound on the candidate pool ranked in memory for the default feed. */
    private static final int MAX_RANKED_POOL = 1500;

    public FeedQueryRepository(NamedParameterJdbcTemplate jdbc, FeedRankingService rankingService) {
        this.jdbc = jdbc;
        this.rankingService = rankingService;
    }

    public PageIdResult findPublicFeedPage(FeedFilter filter, int requestedPage, int pageSize) {
        int safePageSize = Math.max(1, pageSize);
        MapSqlParameterSource params = new MapSqlParameterSource();

        StringBuilder fromWhere = new StringBuilder("""
                FROM posts p
                JOIN blogs b ON b.id = p.blog_id
                LEFT JOIN authors a ON a.id = p.author_id
                LEFT JOIN archived_bodies ab ON ab.post_id = p.id
                WHERE p.curation_status IN ('PUBLISHED', 'FEATURED')
                """);

        if (filter.mode() == HostingMode.ARCHIVED_MIRROR) {
            fromWhere.append(" AND ").append(IS_MIRRORED_SQL);
        } else if (filter.mode() == HostingMode.EXTERNAL_LINK) {
            fromWhere.append(" AND NOT ").append(IS_MIRRORED_SQL);
        }

        if (filter.sourceSlug() != null && !filter.sourceSlug().isBlank()) {
            params.addValue("sourceSlug", filter.sourceSlug().trim());
            fromWhere.append(" AND LOWER(b.slug) = LOWER(:sourceSlug)");
        }

        if (filter.topicSlug() != null && !filter.topicSlug().isBlank()) {
            params.addValue("topicSlug", filter.topicSlug().trim());
            fromWhere.append("""
                     AND EXISTS (
                         SELECT 1 FROM post_topics pt
                         JOIN topics t ON t.id = pt.topic_id
                         WHERE pt.post_id = p.id AND LOWER(t.slug) = LOWER(:topicSlug)
                     )
                    """);
        }

        if (filter.authorFilter() != null && !filter.authorFilter().isBlank()) {
            String cleanAuthor = filter.authorFilter().trim();
            params.addValue("authorFilter", cleanAuthor);
            params.addValue("authorNorm", TopicClassifier.azNormalize(cleanAuthor));
            fromWhere.append(" AND (LOWER(a.slug) = LOWER(:authorFilter)")
                    .append(" OR az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(") = :authorNorm")
                    .append(" OR EXISTS (SELECT 1 FROM unnest(COALESCE(a.aliases, '{}'::text[])) al WHERE az_normalize(al) = :authorNorm)")
                    .append(")");
        }

        String rawQuery = filter.query() != null ? filter.query().trim() : "";
        String normQuery = TopicClassifier.azNormalize(rawQuery).trim();
        boolean hasQuery = !normQuery.isEmpty();
        boolean allowFuzzy = normQuery.length() >= 3;

        if (hasQuery) {
            params.addValue("qNorm", normQuery);
            params.addValue("qPattern", "%" + escapeLike(normQuery) + "%");
            fromWhere.append(" AND (")
                    .append("az_normalize(p.title) LIKE :qPattern ESCAPE '\\'")
                    .append(" OR az_normalize(COALESCE(p.excerpt, '')) LIKE :qPattern ESCAPE '\\'")
                    .append(" OR az_normalize(left(COALESCE(p.raw_text, ''), 100000)) LIKE :qPattern ESCAPE '\\'")
                    .append(" OR az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(") LIKE :qPattern ESCAPE '\\'")
                    .append(" OR EXISTS (SELECT 1 FROM unnest(COALESCE(a.aliases, '{}'::text[])) al WHERE az_normalize(al) LIKE :qPattern ESCAPE '\\')")
                    .append(" OR EXISTS (SELECT 1 FROM post_topics pt2 JOIN topics t2 ON t2.id = pt2.topic_id WHERE pt2.post_id = p.id AND (az_normalize(t2.name_az) LIKE :qPattern ESCAPE '\\' OR t2.slug LIKE :qPattern ESCAPE '\\'))")
                    .append(" OR ").append(FTS_DOCUMENT_SQL).append(" @@ plainto_tsquery('simple', :qNorm)");
            if (allowFuzzy) {
                fromWhere.append(" OR word_similarity(:qNorm, az_normalize(p.title)) >= 0.35")
                        .append(" OR word_similarity(:qNorm, az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(")) >= 0.45");
            }
            fromWhere.append(")");
        }

        Long totalCountObj = jdbc.queryForObject("SELECT COUNT(*) " + fromWhere, params, Long.class);
        long totalCount = totalCountObj != null ? totalCountObj : 0L;
        int totalPages = (int) Math.max(1L, (totalCount + safePageSize - 1L) / safePageSize);
        int clampedPage = Math.max(1, Math.min(requestedPage, totalPages));
        if (totalCount == 0L) {
            return new PageIdResult(List.of(), 0L, 1, 1);
        }

        int offset = (clampedPage - 1) * safePageSize;
        params.addValue("limit", safePageSize);
        params.addValue("offset", offset);

        boolean scopedToSource = (filter.sourceSlug() != null && !filter.sourceSlug().isBlank())
                || (filter.authorFilter() != null && !filter.authorFilter().isBlank());
        if (!hasQuery && !scopedToSource) {
            return findRankedPage(fromWhere.toString(), params, requestedPage, safePageSize);
        }

        String orderBySql;
        if (hasQuery) {
            String fuzzyBoost = allowFuzzy
                    ? " + 4.0 * word_similarity(:qNorm, az_normalize(p.title))"
                    : "";
            orderBySql = """
                    ORDER BY (
                        (CASE WHEN az_normalize(p.title) LIKE :qPattern ESCAPE '\\' THEN 8.0 ELSE 0.0 END)
                        %s
                        + 3.0 * ts_rank_cd(%s, plainto_tsquery('simple', :qNorm))
                        + (CASE WHEN az_normalize(%s) LIKE :qPattern ESCAPE '\\' THEN 5.0 ELSE 0.0 END)
                        + (CASE WHEN EXISTS (
                            SELECT 1 FROM post_topics pt3 JOIN topics t3 ON t3.id = pt3.topic_id
                            WHERE pt3.post_id = p.id AND (az_normalize(t3.name_az) LIKE :qPattern ESCAPE '\\' OR t3.slug LIKE :qPattern ESCAPE '\\')
                          ) THEN 4.0 ELSE 0.0 END)
                        + (CASE WHEN az_normalize(COALESCE(p.excerpt, '')) LIKE :qPattern ESCAPE '\\' THEN 2.0 ELSE 0.0 END)
                        + (CASE WHEN az_normalize(left(COALESCE(p.raw_text, ''), 100000)) LIKE :qPattern ESCAPE '\\' THEN 1.0 ELSE 0.0 END)
                        + (CASE WHEN p.curation_status = 'FEATURED' THEN 0.5 ELSE 0.0 END)
                    ) DESC,
                    COALESCE(p.published_at, p.created_at) DESC,
                    p.id DESC
                    """.formatted(fuzzyBoost, FTS_DOCUMENT_SQL, EFFECTIVE_AUTHOR_SQL);
        } else {
            orderBySql = """
                    ORDER BY CASE WHEN p.curation_status = 'FEATURED' THEN 0 ELSE 1 END,
                             COALESCE(p.published_at, p.created_at) DESC,
                             p.id DESC
                    """;
        }

        String selectIdsSql = "SELECT p.id " + fromWhere + " " + orderBySql + " LIMIT :limit OFFSET :offset";
        List<Long> postIds = jdbc.queryForList(selectIdsSql, params, Long.class);
        return new PageIdResult(postIds, totalCount, clampedPage, totalPages);
    }

    /**
     * Default browse feed: two-pass ranking (base score + greedy source-diversity re-rank) over the
     * whole candidate pool, then sliced into a page. Deterministic within a day, so paging is stable.
     */
    private PageIdResult findRankedPage(String fromWhere, MapSqlParameterSource params,
                                       int requestedPage, int pageSize) {
        params.addValue("pool", MAX_RANKED_POOL);
        List<FeedRankingService.Candidate> pool = jdbc.query(
                "SELECT p.id AS id, p.blog_id AS blog_id, (p.curation_status = 'FEATURED') AS featured, "
                        + IS_MIRRORED_SQL + " AS mirrored, "
                        + "COALESCE(p.curated_at, p.created_at) AS curated_at "
                        + fromWhere
                        + " ORDER BY COALESCE(p.curated_at, p.created_at) DESC, p.id DESC LIMIT :pool",
                params,
                (rs, i) -> new FeedRankingService.Candidate(
                        rs.getLong("id"),
                        rs.getLong("blog_id"),
                        rs.getBoolean("featured"),
                        rs.getBoolean("mirrored"),
                        rs.getTimestamp("curated_at").toInstant()));

        List<Long> ranked = rankingService.rank(pool);
        long total = ranked.size();
        int totalPages = (int) Math.max(1L, (total + pageSize - 1L) / pageSize);
        int page = Math.max(1, Math.min(requestedPage, totalPages));
        int from = (int) Math.min(total, (long) (page - 1) * pageSize);
        int to = (int) Math.min(total, (long) from + pageSize);
        return new PageIdResult(List.copyOf(ranked.subList(from, to)), total, page, totalPages);
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    public record PageIdResult(List<Long> postIds, long totalCount, int page, int totalPages) {
    }
}

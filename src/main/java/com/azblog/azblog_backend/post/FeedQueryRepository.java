package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.topic.TopicClassifier;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Executes filtered, relevance-ranked, and paginated public feed queries using PostgreSQL
 * {@code pg_trgm}, weighted {@code tsvector} full-text search, and {@code az_normalize}.
 */
@Repository
public class FeedQueryRepository {

    public static final String IS_MIRRORED_SQL = """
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

    private static final Pattern NON_TSQUERY_TOKEN = Pattern.compile("[^a-z0-9]+");
    private static final int MAX_TSQUERY_TOKENS = 12;

    private final NamedParameterJdbcTemplate jdbc;
    private final FeedRankingService rankingService;
    private final CacheManager cacheManager;

    public FeedQueryRepository(NamedParameterJdbcTemplate jdbc,
                               FeedRankingService rankingService,
                               CacheManager cacheManager) {
        this.jdbc = jdbc;
        this.rankingService = rankingService;
        this.cacheManager = cacheManager;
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
            fromWhere.append(" AND b.slug = LOWER(:sourceSlug)");
        }

        String normalizedTopicSlug = "";
        if (filter.topicSlug() != null && !filter.topicSlug().isBlank()) {
            normalizedTopicSlug = filter.topicSlug().trim().toLowerCase(Locale.ROOT);
            params.addValue("topicSlug", filter.topicSlug().trim());
            fromWhere.append("""
                     AND EXISTS (
                         SELECT 1 FROM post_topics pt
                         JOIN topics t ON t.id = pt.topic_id
                         WHERE pt.post_id = p.id AND t.slug = LOWER(:topicSlug)
                     )
                    """);
        }

        if (filter.authorFilter() != null && !filter.authorFilter().isBlank()) {
            String cleanAuthor = filter.authorFilter().trim();
            params.addValue("authorFilter", cleanAuthor);
            params.addValue("authorNorm", TopicClassifier.azNormalize(cleanAuthor));
            fromWhere.append(" AND (a.slug = LOWER(:authorFilter)")
                    .append(" OR az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(") = :authorNorm")
                    .append(" OR EXISTS (SELECT 1 FROM unnest(COALESCE(a.aliases, '{}'::text[])) al WHERE az_normalize(al) = :authorNorm)")
                    .append(")");
        }

        String rawQuery = filter.query() != null ? filter.query().trim() : "";
        String normQuery = TopicClassifier.azNormalize(rawQuery).trim();
        boolean hasQuery = !normQuery.isEmpty();
        boolean allowFuzzy = normQuery.length() >= 3;
        String prefixTsQuery = hasQuery ? buildPrefixTsQuery(normQuery) : "";
        boolean hasTsQuery = !prefixTsQuery.isEmpty();

        if (hasQuery) {
            params.addValue("qNorm", normQuery);
            params.addValue("qPattern", "%" + escapeLike(normQuery) + "%");
            if (hasTsQuery) {
                params.addValue("qTsQuery", prefixTsQuery);
            }
            fromWhere.append(" AND (")
                    .append("az_normalize(p.title) LIKE :qPattern ESCAPE '\\'")
                    .append(" OR az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(") LIKE :qPattern ESCAPE '\\'")
                    .append(" OR EXISTS (SELECT 1 FROM unnest(COALESCE(a.aliases, '{}'::text[])) al WHERE az_normalize(al) LIKE :qPattern ESCAPE '\\')")
                    .append(" OR EXISTS (SELECT 1 FROM post_topics pt2 JOIN topics t2 ON t2.id = pt2.topic_id WHERE pt2.post_id = p.id AND (az_normalize(t2.name_az) LIKE :qPattern ESCAPE '\\' OR t2.slug LIKE :qPattern ESCAPE '\\'))");
            if (hasTsQuery) {
                fromWhere.append(" OR ").append(FTS_DOCUMENT_SQL).append(" @@ to_tsquery('simple', :qTsQuery)");
            }
            if (allowFuzzy) {
                fromWhere.append(" OR word_similarity(:qNorm, az_normalize(p.title)) >= 0.35")
                        .append(" OR word_similarity(:qNorm, az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(")) >= 0.45");
            }
            fromWhere.append(")");
        }

        boolean scopedToSource = (filter.sourceSlug() != null && !filter.sourceSlug().isBlank())
                || (filter.authorFilter() != null && !filter.authorFilter().isBlank());
        if (!hasQuery && !scopedToSource) {
            return findRankedPage(fromWhere.toString(), params, filter.mode(), normalizedTopicSlug, requestedPage, safePageSize);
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

        String orderBySql;
        if (hasQuery) {
            String ftsRankBoost = hasTsQuery
                    ? "+ 3.0 * ts_rank_cd(" + FTS_DOCUMENT_SQL + ", to_tsquery('simple', :qTsQuery))"
                    : "";
            String fuzzyBoost = allowFuzzy
                    ? " + 4.0 * word_similarity(:qNorm, az_normalize(p.title))"
                    : "";
            orderBySql = """
                    ORDER BY (
                        (CASE WHEN az_normalize(p.title) LIKE :qPattern ESCAPE '\\' THEN 8.0 ELSE 0.0 END)
                        %s
                        %s
                        + (CASE WHEN az_normalize(%s) LIKE :qPattern ESCAPE '\\' THEN 5.0 ELSE 0.0 END)
                        + (CASE WHEN EXISTS (
                            SELECT 1 FROM post_topics pt3 JOIN topics t3 ON t3.id = pt3.topic_id
                            WHERE pt3.post_id = p.id AND (az_normalize(t3.name_az) LIKE :qPattern ESCAPE '\\' OR t3.slug LIKE :qPattern ESCAPE '\\')
                          ) THEN 4.0 ELSE 0.0 END)
                        + (CASE WHEN p.curation_status = 'FEATURED' THEN 0.5 ELSE 0.0 END)
                    ) DESC,
                    COALESCE(p.published_at, p.created_at) DESC,
                    p.id DESC
                    """.formatted(fuzzyBoost, ftsRankBoost, EFFECTIVE_AUTHOR_SQL);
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
     * Converts a raw or normalized search string into a PostgreSQL {@code to_tsquery('simple', ...)}
     * prefix query ({@code token1:* & token2:*}), stripping non-alphanumeric punctuation.
     */
    public static String buildPrefixTsQuery(String rawOrNormalizedQuery) {
        String normalized = TopicClassifier.azNormalize(rawOrNormalizedQuery);
        if (normalized.isEmpty()) {
            return "";
        }
        return Arrays.stream(NON_TSQUERY_TOKEN.split(normalized))
                .filter(token -> !token.isEmpty())
                .distinct()
                .limit(MAX_TSQUERY_TOKENS)
                .map(token -> token + ":*")
                .collect(Collectors.joining(" & "));
    }

    /**
     * Default browse feed: two-pass ranking (base score + grouped greedy diversity re-rank) over
     * all matching public posts, cached per {@code (mode, topicSlug, day)}.
     */
    private PageIdResult findRankedPage(String fromWhere, MapSqlParameterSource params,
                                        HostingMode mode, String normalizedTopicSlug,
                                        int requestedPage, int pageSize) {
        LocalDate day = LocalDate.now(FeedRankingService.FEED_ZONE);
        String cacheKey = (mode != null ? mode.name() : "ALL") + "|" + normalizedTopicSlug + "|" + day;
        Cache cache = cacheManager != null ? cacheManager.getCache(CacheConfig.DAILY_RANKED_FEED) : null;
        List<Long> rankedIds = cache != null
                ? cache.get(cacheKey, () -> computeDailyRankedIds(fromWhere, params, day))
                : computeDailyRankedIds(fromWhere, params, day);
        if (rankedIds == null || rankedIds.isEmpty()) {
            return new PageIdResult(List.of(), 0L, 1, 1);
        }

        long total = rankedIds.size();
        int totalPages = (int) Math.max(1L, (total + pageSize - 1L) / pageSize);
        int page = Math.max(1, Math.min(requestedPage, totalPages));
        int from = (int) Math.min(total, (long) (page - 1) * pageSize);
        int to = (int) Math.min(total, (long) from + pageSize);
        return new PageIdResult(List.copyOf(rankedIds.subList(from, to)), total, page, totalPages);
    }

    private List<Long> computeDailyRankedIds(String fromWhere, MapSqlParameterSource params, LocalDate day) {
        List<FeedRankingService.Candidate> pool = jdbc.query(
                "SELECT p.id AS id, p.blog_id AS blog_id, (p.curation_status = 'FEATURED') AS featured, "
                        + IS_MIRRORED_SQL + " AS mirrored, "
                        + "COALESCE(p.curated_at, p.created_at) AS curated_at "
                        + fromWhere,
                params,
                (rs, i) -> new FeedRankingService.Candidate(
                        rs.getLong("id"),
                        rs.getLong("blog_id"),
                        rs.getBoolean("featured"),
                        rs.getBoolean("mirrored"),
                        rs.getTimestamp("curated_at").toInstant()));
        if (pool.isEmpty()) {
            return List.of();
        }
        return List.copyOf(rankingService.rank(pool, pool.size(), day, Instant.now()));
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    public record PageIdResult(List<Long> postIds, long totalCount, int page, int totalPages) {
    }
}

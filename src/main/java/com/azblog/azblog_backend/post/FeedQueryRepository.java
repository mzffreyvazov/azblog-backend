package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.cache.CacheConfig;
import com.azblog.azblog_backend.text.AzTextNormalizer;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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
            params.addValue("authorNorm", AzTextNormalizer.azNormalize(cleanAuthor));
            fromWhere.append(" AND (a.slug = LOWER(:authorFilter)")
                    .append(" OR az_normalize(").append(EFFECTIVE_AUTHOR_SQL).append(") = :authorNorm")
                    .append(" OR EXISTS (SELECT 1 FROM unnest(COALESCE(a.aliases, '{}'::text[])) al WHERE az_normalize(al) = :authorNorm)")
                    .append(")");
        }

        String rawQuery = filter.query() != null ? filter.query().trim() : "";
        String normQuery = AzTextNormalizer.azNormalize(rawQuery).trim();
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
        String normalized = AzTextNormalizer.azNormalize(rawOrNormalizedQuery);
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

    /**
     * Fetches lightweight post + blog + author + archive-existence columns for card and triage lists
     * without selecting {@code posts.raw_text}.
     */
    public List<PostProjectionRow> findPostProjectionsByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT p.id AS post_id,
                       p.title AS title,
                       p.canonical_url AS canonical_url,
                       p.wayback_url AS wayback_url,
                       p.author AS raw_author,
                       p.cover_image_url AS cover_image_url,
                       p.published_at AS published_at,
                       p.created_at AS created_at,
                       p.excerpt AS excerpt,
                       p.curator_note AS curator_note,
                       p.word_count AS word_count,
                       p.curation_status AS curation_status,
                       p.flagged_for_review AS flagged_for_review,
                       p.review_reason AS review_reason,
                       b.id AS blog_id,
                       b.slug AS blog_slug,
                       b.name AS blog_name,
                       b.base_url AS blog_base_url,
                       b.hosting_mode AS blog_hosting_mode,
                       b.activity_status AS blog_activity_status,
                       b.author AS blog_author,
                       b.mirror_before_date AS blog_mirror_before_date,
                       a.display_name AS author_display_name,
                       a.slug AS author_slug,
                       (ab.post_id IS NOT NULL) AS has_archived_body
                FROM posts p
                JOIN blogs b ON b.id = p.blog_id
                LEFT JOIN authors a ON a.id = p.author_id
                LEFT JOIN archived_bodies ab ON ab.post_id = p.id
                WHERE p.id IN (:ids)
                """;
        return jdbc.query(sql, new MapSqlParameterSource("ids", ids), (rs, i) -> mapPostProjection(rs));
    }

    /**
     * Fetches reader-route fields for one post in a single query without loading full {@code posts.raw_text}.
     */
    public Optional<PostReaderProjectionRow> findPostReaderProjectionById(Long postId) {
        if (postId == null) {
            return Optional.empty();
        }
        String sql = """
                SELECT p.id AS post_id,
                       p.title AS title,
                       p.canonical_url AS canonical_url,
                       p.wayback_url AS wayback_url,
                       p.author AS raw_author,
                       p.cover_image_url AS cover_image_url,
                       p.published_at AS published_at,
                       p.created_at AS created_at,
                       p.excerpt AS excerpt,
                       COALESCE(NULLIF(TRIM(p.excerpt), ''), LEFT(COALESCE(p.raw_text, ''), 400)) AS description_snippet,
                       p.curator_note AS curator_note,
                       p.word_count AS word_count,
                       p.tags AS tags,
                       p.curation_status AS curation_status,
                       p.flagged_for_review AS flagged_for_review,
                       p.review_reason AS review_reason,
                       b.id AS blog_id,
                       b.slug AS blog_slug,
                       b.name AS blog_name,
                       b.base_url AS blog_base_url,
                       b.hosting_mode AS blog_hosting_mode,
                       b.activity_status AS blog_activity_status,
                       b.author AS blog_author,
                       b.mirror_before_date AS blog_mirror_before_date,
                       a.display_name AS author_display_name,
                       a.slug AS author_slug,
                       (ab.post_id IS NOT NULL) AS has_archived_body,
                       ab.body_markdown AS body_markdown,
                       ab.wayback_timestamp AS wayback_timestamp
                FROM posts p
                JOIN blogs b ON b.id = p.blog_id
                LEFT JOIN authors a ON a.id = p.author_id
                LEFT JOIN archived_bodies ab ON ab.post_id = p.id
                WHERE p.id = :id
                """;
        List<PostReaderProjectionRow> rows = jdbc.query(
                sql,
                new MapSqlParameterSource("id", postId),
                (rs, i) -> new PostReaderProjectionRow(
                        mapPostProjection(rs),
                        rs.getString("description_snippet"),
                        readStringArray(rs.getArray("tags")),
                        rs.getString("body_markdown"),
                        rs.getString("wayback_timestamp")
                )
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static PostProjectionRow mapPostProjection(ResultSet rs) throws SQLException {
        return new PostProjectionRow(
                rs.getLong("post_id"),
                rs.getString("title"),
                rs.getString("canonical_url"),
                rs.getString("wayback_url"),
                rs.getString("raw_author"),
                rs.getString("cover_image_url"),
                rs.getObject("published_at", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("excerpt"),
                rs.getString("curator_note"),
                (Integer) rs.getObject("word_count"),
                CurationStatus.valueOf(rs.getString("curation_status")),
                rs.getBoolean("flagged_for_review"),
                rs.getString("review_reason"),
                new BlogRef(
                        rs.getLong("blog_id"),
                        rs.getString("blog_slug"),
                        rs.getString("blog_name"),
                        rs.getString("blog_base_url"),
                        HostingMode.valueOf(rs.getString("blog_hosting_mode")),
                        ActivityStatus.valueOf(rs.getString("blog_activity_status"))
                ),
                rs.getString("blog_author"),
                rs.getObject("blog_mirror_before_date", LocalDate.class),
                rs.getString("author_display_name"),
                rs.getString("author_slug"),
                rs.getBoolean("has_archived_body")
        );
    }

    private static List<String> readStringArray(Array sqlArray) throws SQLException {
        if (sqlArray == null) {
            return List.of();
        }
        Object raw = sqlArray.getArray();
        if (raw instanceof String[] strings) {
            return Arrays.stream(strings).filter(Objects::nonNull).toList();
        }
        if (raw instanceof Object[] objs) {
            return Arrays.stream(objs).filter(Objects::nonNull).map(Object::toString).toList();
        }
        return List.of();
    }

    public record PostProjectionRow(
            Long id,
            String title,
            String canonicalUrl,
            String waybackUrl,
            String rawAuthor,
            String coverImageUrl,
            OffsetDateTime publishedAt,
            OffsetDateTime createdAt,
            String excerpt,
            String curatorNote,
            Integer wordCount,
            CurationStatus curationStatus,
            boolean flaggedForReview,
            String reviewReason,
            BlogRef blog,
            String blogAuthor,
            LocalDate blogMirrorBeforeDate,
            String authorDisplayName,
            String authorSlug,
            boolean hasArchivedBody
    ) {

        public OffsetDateTime effectivePublishedAt() {
            return publishedAt != null ? publishedAt : createdAt;
        }

        public String displayAuthor() {
            if (authorDisplayName != null && !authorDisplayName.isBlank()) {
                return authorDisplayName;
            }
            if (rawAuthor != null && !rawAuthor.isBlank()) {
                return rawAuthor;
            }
            if (blogAuthor != null && !blogAuthor.isBlank()) {
                return blogAuthor;
            }
            return blog != null && blog.name() != null ? blog.name() : "";
        }

        public boolean hasDistinctAuthor() {
            String display = displayAuthor();
            if (display == null || display.isBlank()) {
                return false;
            }
            if (blog == null || blog.name() == null) {
                return true;
            }
            return !display.trim().equalsIgnoreCase(blog.name().trim());
        }

        public HostingMode effectiveHostingMode() {
            return PostService.resolveEffectiveHostingMode(
                    blog.hostingMode(), blogMirrorBeforeDate, publishedAt, waybackUrl, hasArchivedBody);
        }
    }

    /**
     * Fetches lightweight IDs and timestamps for public mirrored posts included in {@code /sitemap.xml}.
     */
    public List<SitemapPostRow> findSitemapMirroredPosts() {
        String sql = """
                SELECT p.id AS post_id,
                       COALESCE(p.curated_at, p.published_at, p.created_at) AS last_modified
                FROM posts p
                JOIN blogs b ON b.id = p.blog_id
                LEFT JOIN archived_bodies ab ON ab.post_id = p.id
                WHERE p.curation_status IN ('PUBLISHED', 'FEATURED')
                  AND\s""" + IS_MIRRORED_SQL + """
                ORDER BY COALESCE(p.curated_at, p.published_at, p.created_at) DESC NULLS LAST, p.id DESC
                """;
        return jdbc.query(sql, (rs, i) -> new SitemapPostRow(
                rs.getLong("post_id"),
                rs.getObject("last_modified", OffsetDateTime.class)
        ));
    }

    /**
     * Fetches public author slugs and their latest publication/curation timestamps for {@code /sitemap.xml}.
     */
    public List<SitemapAuthorRow> findSitemapAuthors() {
        String sql = """
                SELECT a.slug AS slug,
                       MAX(COALESCE(p.curated_at, p.published_at, p.created_at)) AS last_modified
                FROM authors a
                JOIN posts p ON p.author_id = a.id
                WHERE p.curation_status IN ('PUBLISHED', 'FEATURED')
                  AND a.slug IS NOT NULL AND TRIM(a.slug) <> ''
                GROUP BY a.id, a.slug
                ORDER BY a.slug ASC
                """;
        return jdbc.query(sql, (rs, i) -> new SitemapAuthorRow(
                rs.getString("slug"),
                rs.getObject("last_modified", OffsetDateTime.class)
        ));
    }

    /**
     * Fetches recently curated public posts for {@code /feed.xml} without selecting {@code posts.raw_text}.
     */
    public List<RssFeedPostRow> findRecentPublicPostsForRss(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        String sql = """
                SELECT p.id AS post_id,
                       p.title AS title,
                       p.canonical_url AS canonical_url,
                       p.wayback_url AS wayback_url,
                       p.author AS raw_author,
                       p.published_at AS published_at,
                       p.created_at AS created_at,
                       p.curated_at AS curated_at,
                       p.excerpt AS excerpt,
                       b.name AS blog_name,
                       b.hosting_mode AS blog_hosting_mode,
                       b.author AS blog_author,
                       b.mirror_before_date AS blog_mirror_before_date,
                       a.display_name AS author_display_name,
                       (ab.post_id IS NOT NULL) AS has_archived_body
                FROM posts p
                JOIN blogs b ON b.id = p.blog_id
                LEFT JOIN authors a ON a.id = p.author_id
                LEFT JOIN archived_bodies ab ON ab.post_id = p.id
                WHERE p.curation_status IN ('PUBLISHED', 'FEATURED')
                ORDER BY COALESCE(p.curated_at, p.published_at, p.created_at) DESC NULLS LAST, p.id DESC
                LIMIT :limit
                """;
        return jdbc.query(sql, new MapSqlParameterSource("limit", safeLimit), (rs, i) -> {
            HostingMode mode = PostService.resolveEffectiveHostingMode(
                    HostingMode.valueOf(rs.getString("blog_hosting_mode")),
                    rs.getObject("blog_mirror_before_date", LocalDate.class),
                    rs.getObject("published_at", OffsetDateTime.class),
                    rs.getString("wayback_url"),
                    rs.getBoolean("has_archived_body")
            );
            String authorDisplayName = rs.getString("author_display_name");
            String rawAuthor = rs.getString("raw_author");
            String blogAuthor = rs.getString("blog_author");
            String blogName = rs.getString("blog_name");
            String displayAuthor = resolveDisplayAuthor(authorDisplayName, rawAuthor, blogAuthor, blogName);
            OffsetDateTime curatedAt = rs.getObject("curated_at", OffsetDateTime.class);
            OffsetDateTime publishedAt = rs.getObject("published_at", OffsetDateTime.class);
            OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
            OffsetDateTime pubDate = curatedAt != null ? curatedAt : (publishedAt != null ? publishedAt : createdAt);
            return new RssFeedPostRow(
                    rs.getLong("post_id"),
                    rs.getString("title"),
                    rs.getString("canonical_url"),
                    rs.getString("excerpt"),
                    displayAuthor,
                    blogName,
                    mode,
                    pubDate
            );
        });
    }

    private static String resolveDisplayAuthor(String authorDisplayName,
                                               String rawAuthor,
                                               String blogAuthor,
                                               String blogName) {
        if (authorDisplayName != null && !authorDisplayName.isBlank()) {
            return authorDisplayName;
        }
        if (rawAuthor != null && !rawAuthor.isBlank()) {
            return rawAuthor;
        }
        if (blogAuthor != null && !blogAuthor.isBlank()) {
            return blogAuthor;
        }
        return blogName != null ? blogName : "";
    }

    public record SitemapPostRow(Long id, OffsetDateTime lastModified) {
    }

    public record SitemapAuthorRow(String slug, OffsetDateTime lastModified) {
    }

    public record RssFeedPostRow(
            Long id,
            String title,
            String canonicalUrl,
            String excerpt,
            String displayAuthor,
            String blogName,
            HostingMode effectiveHostingMode,
            OffsetDateTime pubDate
    ) {
    }

    public record PostReaderProjectionRow(
            PostProjectionRow post,
            String descriptionSnippet,
            List<String> tagList,
            String bodyMarkdown,
            String waybackTimestamp
    ) {
    }

    public record PageIdResult(List<Long> postIds, long totalCount, int page, int totalPages) {
    }
}

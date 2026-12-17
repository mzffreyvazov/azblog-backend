package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorRepository;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import com.azblog.azblog_backend.link.PostLinkRepository;
import com.azblog.azblog_backend.link.PostLinkService;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class PostService {

    public static final int DEFAULT_PAGE_SIZE = 24;

    private static final List<CurationStatus> PUBLIC_STATUSES =
            List.of(CurationStatus.PUBLISHED, CurationStatus.FEATURED);

    private static final List<String> PUBLIC_STATUS_NAMES =
            PUBLIC_STATUSES.stream().map(Enum::name).toList();

    private final PostRepository postRepository;
    private final BlogRepository blogRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final MarkdownRendererService markdownRendererService;
    private final FeedQueryRepository feedQueryRepository;
    private final AuthorRepository authorRepository;
    private final TopicService topicService;
    private final PostLinkService postLinkService;
    private final PostLinkRepository postLinkRepository;

    public PostService(PostRepository postRepository,
                       BlogRepository blogRepository,
                       ArchivedBodyRepository archivedBodyRepository,
                       MarkdownRendererService markdownRendererService,
                       FeedQueryRepository feedQueryRepository,
                       AuthorRepository authorRepository,
                       TopicService topicService,
                       PostLinkService postLinkService,
                       PostLinkRepository postLinkRepository) {
        this.postLinkService = postLinkService;
        this.postLinkRepository = postLinkRepository;
        this.postRepository = postRepository;
        this.blogRepository = blogRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.markdownRendererService = markdownRendererService;
        this.feedQueryRepository = feedQueryRepository;
        this.authorRepository = authorRepository;
        this.topicService = topicService;
    }

    public List<Post> getPublicFeed(HostingMode modeFilter, String sourceSlug, String query) {
        return getPublicFeed(modeFilter, sourceSlug, null, query);
    }

    public List<Post> getPublicFeed(HostingMode modeFilter, String sourceSlug, String authorFilter, String query) {
        FeedFilter filter = new FeedFilter(modeFilter, sourceSlug, null, authorFilter, query);
        return getPublicFeedPage(filter, 1, 10_000).posts();
    }

    public FeedPage getPublicFeedPage(FeedFilter filter, int page) {
        return getPublicFeedPage(filter, page, DEFAULT_PAGE_SIZE);
    }

    public FeedPage getPublicFeedPage(FeedFilter filter, int page, int pageSize) {
        int safeSize = Math.max(1, pageSize);
        FeedQueryRepository.PageIdResult idPage = feedQueryRepository.findPublicFeedPage(filter, page, safeSize);
        List<Long> orderedIds = idPage.postIds();
        if (orderedIds.isEmpty()) {
            return new FeedPage(
                    List.of(),
                    idPage.totalCount(),
                    idPage.page(),
                    safeSize,
                    idPage.totalPages(),
                    FeedPage.buildPageNumbers(idPage.page(), idPage.totalPages())
            );
        }

        Map<Long, Post> byId = postRepository.findAllByIdInWithBlog(orderedIds).stream()
                .collect(Collectors.toMap(Post::getId, Function.identity()));
        List<Post> posts = orderedIds.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .toList();

        hydratePostCollections(posts);

        return new FeedPage(
                posts,
                idPage.totalCount(),
                idPage.page(),
                safeSize,
                idPage.totalPages(),
                FeedPage.buildPageNumbers(idPage.page(), idPage.totalPages())
        );
    }

    public List<Post> getPublicPostsByIds(List<Long> requestedIds) {
        if (requestedIds == null || requestedIds.isEmpty()) {
            return List.of();
        }
        List<Long> uniqueIds = requestedIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .limit(200)
                .toList();
        if (uniqueIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Post> byId = postRepository.findAllByIdInWithBlog(uniqueIds).stream()
                .filter(p -> p.getCurationStatus() == CurationStatus.PUBLISHED
                        || p.getCurationStatus() == CurationStatus.FEATURED)
                .collect(Collectors.toMap(Post::getId, Function.identity()));
        List<Post> ordered = uniqueIds.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .toList();
        hydratePostCollections(ordered);
        return ordered;
    }

    private void hydratePostCollections(List<Post> posts) {
        if (posts.isEmpty()) {
            return;
        }
        List<Long> ids = posts.stream().map(Post::getId).toList();
        Set<Long> archivedIds = archivedBodyRepository.findPostIdsWithBody(ids);
        Map<Long, List<Topic>> topicsByPostId = topicService.getTopicsByPostIds(ids);
        for (Post post : posts) {
            post.setEffectiveHostingMode(resolveEffectiveHostingMode(post, archivedIds.contains(post.getId())));
            post.setCanonicalTopics(topicsByPostId.getOrDefault(post.getId(), List.of()));
        }
    }

    public List<PublicAuthorSummary> getPublicAuthors() {
        List<Object[]> countRows = authorRepository.findPublicAuthorIdsWithCounts(PUBLIC_STATUS_NAMES);
        if (countRows.isEmpty()) {
            return List.of();
        }

        List<Long> authorIds = new ArrayList<>(countRows.size());
        Map<Long, Long> countsById = new LinkedHashMap<>();
        for (Object[] row : countRows) {
            if (row[0] != null && row[1] != null) {
                long authorId = ((Number) row[0]).longValue();
                long count = ((Number) row[1]).longValue();
                authorIds.add(authorId);
                countsById.put(authorId, count);
            }
        }

        Map<Long, Author> authorsById = authorRepository.findAllById(authorIds).stream()
                .collect(Collectors.toMap(Author::getId, Function.identity()));

        Map<Long, List<String>> sourcesByAuthorId = new HashMap<>();
        for (Object[] pair : authorRepository.findPublicAuthorBlogPairs(PUBLIC_STATUS_NAMES)) {
            if (pair[0] != null && pair[1] != null) {
                long authorId = ((Number) pair[0]).longValue();
                sourcesByAuthorId.computeIfAbsent(authorId, k -> new ArrayList<>())
                        .add(pair[1].toString());
            }
        }

        List<PublicAuthorSummary> result = new ArrayList<>(authorIds.size());
        for (Long authorId : authorIds) {
            Author author = authorsById.get(authorId);
            if (author == null) {
                continue;
            }
            result.add(new PublicAuthorSummary(
                    author.getId(),
                    author.getSlug(),
                    author.getDisplayName(),
                    List.copyOf(author.getAliasList()),
                    countsById.getOrDefault(authorId, 0L),
                    List.copyOf(sourcesByAuthorId.getOrDefault(authorId, List.of()))
            ));
        }
        return result;
    }

    public Optional<AuthorProfileView> getAuthorProfile(String slug, String topicSlug, int page) {
        if (slug == null || slug.isBlank()) {
            return Optional.empty();
        }
        Optional<Author> authorOpt = authorRepository.findBySlug(slug.trim());
        if (authorOpt.isEmpty()) {
            return Optional.empty();
        }

        Author author = authorOpt.get();
        List<Object[]> statsRows = postRepository.findPublicStatsForAuthor(author.getId(), PUBLIC_STATUSES);
        long totalPostCount = 0L;
        Integer earliestYear = null;
        Integer latestYear = null;
        if (!statsRows.isEmpty()) {
            Object[] stats = statsRows.get(0);
            if (stats[2] != null) {
                totalPostCount = ((Number) stats[2]).longValue();
            }
            if (stats[0] instanceof OffsetDateTime minDt) {
                earliestYear = minDt.withOffsetSameInstant(ZoneOffset.UTC).getYear();
            }
            if (stats[1] instanceof OffsetDateTime maxDt) {
                latestYear = maxDt.withOffsetSameInstant(ZoneOffset.UTC).getYear();
            }
        }

        List<Object[]> sourceCountRows = postRepository.findPublicSourceCountsForAuthor(author.getId(), PUBLIC_STATUSES);
        List<Long> blogIds = sourceCountRows.stream()
                .map(r -> ((Number) r[0]).longValue())
                .toList();
        Map<Long, Blog> blogsById = blogIds.isEmpty()
                ? Map.of()
                : blogRepository.findAllById(blogIds).stream()
                .collect(Collectors.toMap(Blog::getId, Function.identity()));

        List<PublicSourceSummary> sources = new ArrayList<>(sourceCountRows.size());
        for (Object[] row : sourceCountRows) {
            long blogId = ((Number) row[0]).longValue();
            long count = ((Number) row[1]).longValue();
            Blog blog = blogsById.get(blogId);
            if (blog != null) {
                sources.add(new PublicSourceSummary(blog, count));
            }
        }

        List<TopicService.TopicSummary> topics = topicService.getPublicTopicSummariesForAuthor(author.getId());
        FeedPage feedPage = getPublicFeedPage(
                new FeedFilter(null, null, topicSlug, author.getSlug(), null),
                page,
                DEFAULT_PAGE_SIZE
        );

        String safeAvatarUrl = (UrlNormalizer.isHttpUrl(author.getAvatarUrl())
                || UrlNormalizer.isSafeLocalPath(author.getAvatarUrl()))
                ? author.getAvatarUrl().trim()
                : null;

        return Optional.of(new AuthorProfileView(
                author.getId(),
                author.getDisplayName(),
                author.getSlug(),
                author.getBio(),
                safeAvatarUrl,
                author.getPublicExternalLinks(),
                List.copyOf(sources),
                topics,
                totalPostCount,
                earliestYear,
                latestYear,
                feedPage
        ));
    }

    public List<PublicSourceSummary> getPublicSources() {
        Map<Long, Long> countsByBlogId = new HashMap<>();
        for (Object[] row : postRepository.countPublicPostsByBlog(PUBLIC_STATUSES)) {
            if (row[0] != null && row[1] != null) {
                countsByBlogId.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
        }
        return blogRepository.findAllByOrderByNameAsc().stream()
                .map(blog -> new PublicSourceSummary(blog, countsByBlogId.getOrDefault(blog.getId(), 0L)))
                .toList();
    }

    public Optional<ArchivedPostView> getArchivedPostForReader(Long postId) {
        return postRepository.findByIdWithBlog(postId).map(post -> {
            ArchivedBody body = archivedBodyRepository.findById(postId).orElse(null);
            HostingMode effectiveMode = resolveEffectiveHostingMode(post, body != null);
            post.setEffectiveHostingMode(effectiveMode);
            post.setCanonicalTopics(topicService.getTopicsForPost(postId));
            if (effectiveMode != HostingMode.ARCHIVED_MIRROR) {
                return new ArchivedPostView(post, null, "", List.of());
            }
            String renderedHtml = body != null
                    ? markdownRendererService.renderSafeHtml(body.getBodyMarkdown(), postLinkService.rewriterFor(postId))
                    : "";
            return new ArchivedPostView(post, body, renderedHtml, postLinkRepository.findBacklinks(postId, 20));
        });
    }

    public static HostingMode resolveEffectiveHostingMode(Post post, boolean hasArchivedBody) {
        if (post.getBlog().getHostingMode() == HostingMode.ARCHIVED_MIRROR) {
            return HostingMode.ARCHIVED_MIRROR;
        }
        if (hasArchivedBody && (post.getWaybackUrl() != null || post.getBlog().shouldMirrorLocally(post.getPublishedAt()))) {
            return HostingMode.ARCHIVED_MIRROR;
        }
        return HostingMode.EXTERNAL_LINK;
    }

    public record PublicAuthorSummary(
            Long id,
            String slug,
            String name,
            List<String> aliases,
            long postCount,
            List<String> sources
    ) {
    }

    public record PublicSourceSummary(Blog blog, long postCount) {
    }

    public record AuthorProfileView(
            Long id,
            String displayName,
            String slug,
            String bio,
            String avatarUrl,
            Map<String, String> publicExternalLinks,
            List<PublicSourceSummary> sources,
            List<TopicService.TopicSummary> topics,
            long totalPostCount,
            Integer earliestYear,
            Integer latestYear,
            FeedPage feedPage
    ) {
    }

    public record ArchivedPostView(Post post, ArchivedBody archivedBody, String renderedHtml,
                                   List<PostLinkRepository.Backlink> backlinks) {
    }
}

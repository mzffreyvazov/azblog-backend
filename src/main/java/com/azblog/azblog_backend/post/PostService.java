package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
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

    private static final List<CurationStatus> PUBLIC_STATUSES =
            List.of(CurationStatus.PUBLISHED, CurationStatus.FEATURED);

    private static final List<String> PUBLIC_STATUS_NAMES =
            PUBLIC_STATUSES.stream().map(Enum::name).toList();

    private final PostRepository postRepository;
    private final BlogRepository blogRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final MarkdownRendererService markdownRendererService;

    public PostService(PostRepository postRepository,
                       BlogRepository blogRepository,
                       ArchivedBodyRepository archivedBodyRepository,
                       MarkdownRendererService markdownRendererService) {
        this.postRepository = postRepository;
        this.blogRepository = blogRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.markdownRendererService = markdownRendererService;
    }

    public List<Post> getPublicFeed(HostingMode modeFilter, String sourceSlug, String query) {
        return getPublicFeed(modeFilter, sourceSlug, null, query);
    }

    public List<Post> getPublicFeed(HostingMode modeFilter, String sourceSlug, String authorFilter, String query) {
        List<Post> posts;
        if (query != null && !query.isBlank()) {
            String pattern = "%" + query.trim() + "%";
            List<Long> orderedIds = postRepository.searchPublicPostIds(PUBLIC_STATUS_NAMES, pattern);
            if (orderedIds.isEmpty()) {
                return List.of();
            }
            Map<Long, Post> byId = postRepository.findAllByIdInWithBlog(orderedIds).stream()
                    .collect(Collectors.toMap(Post::getId, Function.identity()));
            posts = orderedIds.stream()
                    .map(byId::get)
                    .filter(Objects::nonNull)
                    .toList();
        } else {
            posts = postRepository.findPublicPosts(PUBLIC_STATUSES);
        }

        if (!posts.isEmpty()) {
            List<Long> ids = posts.stream().map(Post::getId).toList();
            Set<Long> archivedIds = archivedBodyRepository.findPostIdsWithBody(ids);
            for (Post post : posts) {
                post.setEffectiveHostingMode(resolveEffectiveHostingMode(post, archivedIds.contains(post.getId())));
            }
        }

        String cleanAuthor = authorFilter != null && !authorFilter.isBlank() ? authorFilter.trim() : null;
        return posts.stream()
                .filter(p -> modeFilter == null || p.getEffectiveHostingMode() == modeFilter)
                .filter(p -> sourceSlug == null || sourceSlug.isBlank() || sourceSlug.equalsIgnoreCase(p.getBlog().getSlug()))
                .filter(p -> cleanAuthor == null || cleanAuthor.equalsIgnoreCase(p.getDisplayAuthor().trim()))
                .toList();
    }

    public List<PublicAuthorSummary> getPublicAuthors() {
        List<Object[]> countRows = postRepository.findDistinctPublicAuthorsWithCounts(PUBLIC_STATUSES);
        Map<String, Set<String>> sourcesByAuthor = new HashMap<>();
        for (Object[] pair : postRepository.findPublicAuthorSourcePairs(PUBLIC_STATUSES)) {
            if (pair[0] != null && pair[1] != null) {
                sourcesByAuthor.computeIfAbsent(pair[0].toString(), k -> new LinkedHashSet<>())
                        .add(pair[1].toString());
            }
        }

        List<PublicAuthorSummary> authors = new ArrayList<>(countRows.size());
        for (Object[] row : countRows) {
            if (row[0] == null) {
                continue;
            }
            String name = row[0].toString();
            long count = ((Number) row[1]).longValue();
            List<String> sources = List.copyOf(sourcesByAuthor.getOrDefault(name, Set.of()));
            authors.add(new PublicAuthorSummary(name, count, sources));
        }
        return authors;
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
            if (effectiveMode != HostingMode.ARCHIVED_MIRROR) {
                return new ArchivedPostView(post, null, "");
            }
            String renderedHtml = body != null
                    ? markdownRendererService.renderSafeHtml(body.getBodyMarkdown())
                    : "";
            return new ArchivedPostView(post, body, renderedHtml);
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

    public record PublicAuthorSummary(String name, long postCount, List<String> sources) {
    }

    public record PublicSourceSummary(Blog blog, long postCount) {
    }

    public record ArchivedPostView(Post post, ArchivedBody archivedBody, String renderedHtml) {
    }
}

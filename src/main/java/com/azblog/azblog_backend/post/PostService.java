package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.blog.HostingMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
    private final ArchivedBodyRepository archivedBodyRepository;
    private final MarkdownRendererService markdownRendererService;

    public PostService(PostRepository postRepository,
                       ArchivedBodyRepository archivedBodyRepository,
                       MarkdownRendererService markdownRendererService) {
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.markdownRendererService = markdownRendererService;
    }

    public List<Post> getPublicFeed(HostingMode modeFilter, String sourceSlug, String query) {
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

        return posts.stream()
                .filter(p -> modeFilter == null || p.getBlog().getHostingMode() == modeFilter)
                .filter(p -> sourceSlug == null || sourceSlug.isBlank() || sourceSlug.equalsIgnoreCase(p.getBlog().getSlug()))
                .toList();
    }

    public Optional<ArchivedPostView> getArchivedPostForReader(Long postId) {
        return postRepository.findByIdWithBlog(postId).map(post -> {
            if (post.getBlog().getHostingMode() != HostingMode.ARCHIVED_MIRROR) {
                return new ArchivedPostView(post, null, "");
            }
            ArchivedBody body = archivedBodyRepository.findById(postId).orElse(null);
            String renderedHtml = body != null
                    ? markdownRendererService.renderSafeHtml(body.getBodyMarkdown())
                    : "";
            return new ArchivedPostView(post, body, renderedHtml);
        });
    }

    public record ArchivedPostView(Post post, ArchivedBody archivedBody, String renderedHtml) {
    }
}

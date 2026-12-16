package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.media.MediaUrlResolver;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.Topic;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/posts")
public class BookmarkApiController {

    private final PostService postService;
    private final AzDateFormatter azDateFormatter;
    private final PlaceholderBannerService placeholderBannerService;
    private final MediaUrlResolver mediaUrlResolver;

    public BookmarkApiController(PostService postService,
                                 AzDateFormatter azDateFormatter,
                                 PlaceholderBannerService placeholderBannerService,
                                 MediaUrlResolver mediaUrlResolver) {
        this.postService = postService;
        this.azDateFormatter = azDateFormatter;
        this.placeholderBannerService = placeholderBannerService;
        this.mediaUrlResolver = mediaUrlResolver;
    }

    @PostMapping("/batch")
    public List<SavedPostDto> batch(@RequestBody(required = false) BatchRequest request) {
        if (request == null || request.ids() == null || request.ids().isEmpty()) {
            return List.of();
        }
        List<Long> boundedIds = request.ids().size() > 500
                ? request.ids().subList(0, 500)
                : request.ids();
        List<Post> posts = postService.getPublicPostsByIds(boundedIds);
        return posts.stream().map(this::toDto).toList();
    }

    private SavedPostDto toDto(Post post) {
        List<String> topics = post.getCanonicalTopics().stream()
                .limit(2)
                .map(Topic::getNameAz)
                .toList();
        return new SavedPostDto(
                post.getId(),
                post.getTitle(),
                post.getExcerpt() != null ? post.getExcerpt() : "",
                post.getDisplayAuthor(),
                post.getBlog().getName(),
                azDateFormatter.domainLabel(post.getBlog().getBaseUrl()),
                post.getEffectiveHostingMode().name(),
                post.getCanonicalUrl(),
                "/posts/" + post.getId(),
                post.getWaybackUrl(),
                mediaUrlResolver.resolve(post.getCoverImageUrl()),
                placeholderBannerService.bannerForPost(post.getId()),
                post.getCurationStatus().name(),
                azDateFormatter.day(post.getEffectivePublishedAt()),
                azDateFormatter.shortMonth(post.getEffectivePublishedAt()),
                azDateFormatter.year(post.getEffectivePublishedAt()),
                topics
        );
    }

    public record BatchRequest(List<Long> ids) {
    }

    public record SavedPostDto(
            Long id,
            String title,
            String excerpt,
            String author,
            String blogName,
            String domainLabel,
            String hostingMode,
            String canonicalUrl,
            String readerUrl,
            String waybackUrl,
            String coverImageUrl,
            String placeholderUrl,
            String curationStatus,
            String day,
            String shortMonth,
            String year,
            List<String> topics
    ) {
    }
}

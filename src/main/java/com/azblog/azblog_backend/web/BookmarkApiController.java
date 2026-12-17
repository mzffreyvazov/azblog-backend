package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.media.MediaUrlResolver;
import com.azblog.azblog_backend.post.PostCardView;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.post.TopicRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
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
    public List<SavedPostDto> batch(@RequestBody(required = false) @Valid BatchRequest request) {
        if (request == null || request.ids() == null || request.ids().isEmpty()) {
            return List.of();
        }
        List<PostCardView> posts = postService.getPublicPostsByIds(request.ids());
        return posts.stream().map(this::toDto).toList();
    }

    private SavedPostDto toDto(PostCardView post) {
        List<String> topics = post.canonicalTopics().stream()
                .limit(2)
                .map(TopicRef::nameAz)
                .toList();
        return new SavedPostDto(
                post.id(),
                post.title(),
                post.excerpt() != null ? post.excerpt() : "",
                post.displayAuthor(),
                post.blog().name(),
                azDateFormatter.domainLabel(post.blog().baseUrl()),
                post.effectiveHostingMode().name(),
                post.canonicalUrl(),
                "/posts/" + post.id(),
                post.waybackUrl(),
                mediaUrlResolver.resolve(post.coverImageUrl()),
                placeholderBannerService.bannerForPost(post.id()),
                post.curationStatus().name(),
                azDateFormatter.day(post.effectivePublishedAt()),
                azDateFormatter.shortMonth(post.effectivePublishedAt()),
                azDateFormatter.year(post.effectivePublishedAt()),
                topics
        );
    }

    public record BatchRequest(@Size(max = 500) List<Long> ids) {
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

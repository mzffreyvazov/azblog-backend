package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorResolutionService;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedFilter;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Controller
public class FeedController {

    private final PostService postService;
    private final BlogRepository blogRepository;
    private final TopicService topicService;
    private final TopicRepository topicRepository;
    private final AuthorResolutionService authorResolutionService;
    private final AzDateFormatter azDateFormatter;
    private final PlaceholderBannerService placeholderBannerService;

    public FeedController(PostService postService,
                          BlogRepository blogRepository,
                          TopicService topicService,
                          TopicRepository topicRepository,
                          AuthorResolutionService authorResolutionService,
                          AzDateFormatter azDateFormatter,
                          PlaceholderBannerService placeholderBannerService) {
        this.postService = postService;
        this.blogRepository = blogRepository;
        this.topicService = topicService;
        this.topicRepository = topicRepository;
        this.authorResolutionService = authorResolutionService;
        this.azDateFormatter = azDateFormatter;
        this.placeholderBannerService = placeholderBannerService;
    }

    @ModelAttribute("azDates")
    public AzDateFormatter azDates() {
        return azDateFormatter;
    }

    @ModelAttribute("placeholderBanners")
    public PlaceholderBannerService placeholderBanners() {
        return placeholderBannerService;
    }

    @GetMapping("/")
    public String index(@RequestParam(name = "mode", defaultValue = "all") String mode,
                        @RequestParam(name = "source", required = false) String source,
                        @RequestParam(name = "topic", required = false) String topic,
                        @RequestParam(name = "author", required = false) String author,
                        @RequestParam(name = "q", required = false) String query,
                        @RequestParam(name = "page", defaultValue = "1") int page,
                        Model model) {
        String normalizedMode = normalizeMode(mode);
        HostingMode hostingMode = switch (normalizedMode) {
            case "active" -> HostingMode.EXTERNAL_LINK;
            case "archive" -> HostingMode.ARCHIVED_MIRROR;
            default -> null;
        };

        FeedFilter filter = new FeedFilter(hostingMode, source, topic, author, query);
        FeedPage feedPage = postService.getPublicFeedPage(filter, page);
        List<Blog> blogs = blogRepository.findAllByOrderByNameAsc();
        List<TopicService.TopicSummary> topics = topicService.getPublicTopicSummaries();

        String cleanSource = source != null ? source.trim() : "";
        String activeSourceName = blogs.stream()
                .filter(b -> !cleanSource.isEmpty() && cleanSource.equalsIgnoreCase(b.getSlug()))
                .map(Blog::getName)
                .findFirst()
                .orElse(cleanSource);

        String cleanTopic = topic != null ? topic.trim() : "";
        String activeTopicName = cleanTopic.isEmpty()
                ? ""
                : topicRepository.findBySlug(cleanTopic.toLowerCase())
                .map(Topic::getNameAz)
                .orElse(cleanTopic);

        String cleanAuthor = author != null ? author.trim() : "";
        Author matchedAuthor = cleanAuthor.isEmpty()
                ? null
                : authorResolutionService.findBySlugOrNameOrAlias(cleanAuthor).orElse(null);

        model.addAttribute("feedPage", feedPage);
        model.addAttribute("posts", feedPage.posts());
        model.addAttribute("blogs", blogs);
        model.addAttribute("topics", topics);
        model.addAttribute("activeMode", normalizedMode);
        model.addAttribute("activeSource", cleanSource);
        model.addAttribute("activeSourceName", activeSourceName);
        model.addAttribute("activeTopic", cleanTopic);
        model.addAttribute("activeTopicName", activeTopicName);
        model.addAttribute("activeAuthor", cleanAuthor);
        model.addAttribute("activeAuthorSlug", matchedAuthor != null ? matchedAuthor.getSlug() : null);
        model.addAttribute("activeAuthorName", matchedAuthor != null ? matchedAuthor.getDisplayName() : cleanAuthor);
        model.addAttribute("query", query != null ? query.trim() : "");
        return "feed/index";
    }

    @GetMapping("/authors")
    public String authors(Model model) {
        model.addAttribute("authors", postService.getPublicAuthors());
        model.addAttribute("sources", postService.getPublicSources());
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "authors");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        return "authors/index";
    }

    @GetMapping("/authors/{slug}")
    public String authorProfile(@PathVariable("slug") String slug,
                                @RequestParam(name = "topic", required = false) String topic,
                                @RequestParam(name = "page", defaultValue = "1") int page,
                                Model model) {
        PostService.AuthorProfileView profile = postService.getAuthorProfile(slug, topic, page)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Author not found"));

        String cleanTopic = topic != null ? topic.trim() : "";
        String activeTopicName = cleanTopic.isEmpty()
                ? ""
                : topicRepository.findBySlug(cleanTopic.toLowerCase())
                .map(Topic::getNameAz)
                .orElse(cleanTopic);

        model.addAttribute("profile", profile);
        model.addAttribute("feedPage", profile.feedPage());
        model.addAttribute("posts", profile.feedPage().posts());
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "authors");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", cleanTopic);
        model.addAttribute("activeTopicName", activeTopicName);
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        return "authors/profile";
    }

    @GetMapping("/posts/{id}")
    public String reader(@PathVariable("id") Long id, Model model) {
        PostService.ArchivedPostView view = postService.getArchivedPostForReader(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found"));

        Post post = view.post();
        if (post.getCurationStatus() == CurationStatus.REJECTED) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
        }
        if (post.getEffectiveHostingMode() == HostingMode.EXTERNAL_LINK) {
            return "redirect:" + post.getCanonicalUrl();
        }

        model.addAttribute("post", post);
        model.addAttribute("archivedBody", view.archivedBody());
        model.addAttribute("renderedHtml", view.renderedHtml());
        model.addAttribute("backlinks", view.backlinks());
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "archive");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        return "post/reader";
    }

    private String normalizeMode(String mode) {
        if ("active".equalsIgnoreCase(mode)) {
            return "active";
        }
        if ("archive".equalsIgnoreCase(mode)) {
            return "archive";
        }
        return "all";
    }
}

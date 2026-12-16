package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.author.AuthorResolutionService;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedFilter;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.security.AdminSecurity;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicRepository;
import com.azblog.azblog_backend.topic.TopicService;
import com.azblog.azblog_backend.triage.TriageService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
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

    private static final int MAX_SEARCH_QUERY_LENGTH = 100;
    private static final int MAX_FEED_PAGE = 1000;

    private final PostService postService;
    private final BlogRepository blogRepository;
    private final TopicService topicService;
    private final TopicRepository topicRepository;
    private final AuthorResolutionService authorResolutionService;
    private final AzDateFormatter azDateFormatter;
    private final PlaceholderBannerService placeholderBannerService;
    private final TriageService triageService;
    private final PageMetaFactory pageMetaFactory;

    public FeedController(PostService postService,
                          BlogRepository blogRepository,
                          TopicService topicService,
                          TopicRepository topicRepository,
                          AuthorResolutionService authorResolutionService,
                          AzDateFormatter azDateFormatter,
                          PlaceholderBannerService placeholderBannerService,
                          TriageService triageService,
                          PageMetaFactory pageMetaFactory) {
        this.postService = postService;
        this.blogRepository = blogRepository;
        this.topicService = topicService;
        this.topicRepository = topicRepository;
        this.authorResolutionService = authorResolutionService;
        this.azDateFormatter = azDateFormatter;
        this.placeholderBannerService = placeholderBannerService;
        this.triageService = triageService;
        this.pageMetaFactory = pageMetaFactory;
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
                        HttpServletRequest request,
                        Model model) {
        String normalizedMode = normalizeMode(mode);
        HostingMode hostingMode = switch (normalizedMode) {
            case "active" -> HostingMode.EXTERNAL_LINK;
            case "archive" -> HostingMode.ARCHIVED_MIRROR;
            default -> null;
        };

        String boundedQuery = normalizeSearchQuery(query);
        int boundedPage = Math.max(1, Math.min(page, MAX_FEED_PAGE));

        FeedFilter filter = new FeedFilter(hostingMode, source, topic, author, boundedQuery);
        FeedPage feedPage = postService.getPublicFeedPage(filter, boundedPage);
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

        String resolvedAuthorName = matchedAuthor != null ? matchedAuthor.getDisplayName() : cleanAuthor;
        String cleanQuery = boundedQuery != null ? boundedQuery : "";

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
        model.addAttribute("activeAuthorName", resolvedAuthorName);
        model.addAttribute("query", cleanQuery);
        model.addAttribute("pageMeta", pageMetaFactory.forFeed(
                request,
                normalizedMode,
                cleanSource,
                activeSourceName,
                cleanTopic,
                activeTopicName,
                cleanAuthor,
                resolvedAuthorName,
                cleanQuery,
                feedPage.page()
        ));
        return "feed/index";
    }

    @GetMapping("/saved")
    public String saved(HttpServletRequest request, Model model) {
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "saved");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        model.addAttribute("pageMeta", pageMetaFactory.forSaved(request));
        return "saved/index";
    }

    @GetMapping("/authors")
    public String authors(HttpServletRequest request, Model model) {
        model.addAttribute("authors", postService.getPublicAuthors());
        model.addAttribute("sources", postService.getPublicSources());
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "authors");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        model.addAttribute("pageMeta", pageMetaFactory.forAuthorsDirectory(request));
        return "authors/index";
    }

    @GetMapping("/authors/{slug}")
    public String authorProfile(@PathVariable("slug") String slug,
                                @RequestParam(name = "topic", required = false) String topic,
                                @RequestParam(name = "page", defaultValue = "1") int page,
                                HttpServletRequest request,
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
        model.addAttribute("pageMeta", pageMetaFactory.forAuthorProfile(request, profile));
        return "authors/profile";
    }

    @GetMapping("/posts/{id}")
    public String reader(@PathVariable("id") Long id,
                         @RequestParam(name = "fromTriage", defaultValue = "false") boolean fromTriage,
                         @RequestParam(name = "status", required = false) CurationStatus triageStatusParam,
                         @RequestParam(name = "author", required = false) String triageAuthorParam,
                         @RequestParam(name = "page", defaultValue = "1") int triagePageParam,
                         Authentication authentication,
                         HttpServletRequest request,
                         Model model) {
        PostService.ArchivedPostView view = postService.getArchivedPostForReader(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found"));

        Post post = view.post();
        boolean isAdmin = AdminSecurity.isAdmin(authentication);
        boolean isPublic = post.getCurationStatus() == CurationStatus.PUBLISHED
                || post.getCurationStatus() == CurationStatus.FEATURED;
        if (!isAdmin && !isPublic) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
        }
        if (post.getEffectiveHostingMode() == HostingMode.EXTERNAL_LINK) {
            String canonicalUrl = post.getCanonicalUrl();
            if (canonicalUrl == null || (!canonicalUrl.startsWith("http://") && !canonicalUrl.startsWith("https://"))) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
            }
            return "redirect:" + canonicalUrl;
        }

        boolean effectiveFromTriage = isAdmin && fromTriage;
        boolean showTriageBar = isAdmin && (effectiveFromTriage
                || post.getCurationStatus() == CurationStatus.PENDING
                || post.getCurationStatus() == CurationStatus.REJECTED);
        CurationStatus triageStatus = triageStatusParam != null ? triageStatusParam : post.getCurationStatus();
        String cleanTriageAuthor = triageAuthorParam != null && !triageAuthorParam.isBlank()
                ? triageAuthorParam.trim() : "";
        int safeTriagePage = Math.max(1, triagePageParam);
        Long nextTriagePostId = showTriageBar
                ? triageService.findNextReadablePostId(triageStatus, cleanTriageAuthor, post.getId()).orElse(null)
                : null;

        boolean hasEmbeddedVideo = (view.archivedBody() != null
                && VideoEmbed.countInMarkdown(view.archivedBody().getBodyMarkdown()) > 0)
                || (view.renderedHtml() != null && view.renderedHtml().contains("reader-video"));
        boolean showVideoFallbackNotice = !hasEmbeddedVideo && titleMentionsVideo(post.getTitle());

        model.addAttribute("post", post);
        model.addAttribute("archivedBody", view.archivedBody());
        model.addAttribute("renderedHtml", view.renderedHtml());
        model.addAttribute("backlinks", view.backlinks());
        model.addAttribute("showVideoFallbackNotice", showVideoFallbackNotice);
        model.addAttribute("showTriageBar", showTriageBar);
        model.addAttribute("fromTriage", effectiveFromTriage);
        model.addAttribute("triageStatus", triageStatus);
        model.addAttribute("triageAuthor", cleanTriageAuthor);
        model.addAttribute("triagePage", safeTriagePage);
        model.addAttribute("nextTriagePostId", nextTriagePostId);
        if (showTriageBar) {
            model.addAttribute("allTopics", topicService.getAllTopics());
            model.addAttribute("isManualTopics", !triageService.getManualTopicPostIds(List.of(post)).isEmpty());
        }
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "archive");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        model.addAttribute("pageMeta", pageMetaFactory.forPost(request, post, view.archivedBody()));
        return "post/reader";
    }

    private boolean titleMentionsVideo(String title) {
        if (title == null || title.isBlank()) {
            return false;
        }
        String lower = title.toLowerCase(java.util.Locale.forLanguageTag("az"))
                .replace('ı', 'i')
                .replace('í', 'i');
        return lower.contains("video");
    }

    private String normalizeSearchQuery(String query) {
        if (query == null) {
            return null;
        }
        String trimmed = query.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > MAX_SEARCH_QUERY_LENGTH
                ? trimmed.substring(0, MAX_SEARCH_QUERY_LENGTH)
                : trimmed;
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

package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.ingestion.IngestionOrchestrator;
import com.azblog.azblog_backend.ingestion.IngestionResult;
import com.azblog.azblog_backend.link.ExternalLinkCheckService;
import com.azblog.azblog_backend.link.PostLinkService;
import com.azblog.azblog_backend.media.MediaBackfillService;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.FeedPage;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.security.AdminSecurity;
import com.azblog.azblog_backend.topic.Topic;
import com.azblog.azblog_backend.topic.TopicService;
import com.azblog.azblog_backend.triage.AdminJobCoordinator;
import com.azblog.azblog_backend.triage.TriagePostView;
import com.azblog.azblog_backend.triage.TriageService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/admin")
public class AdminTriageController {

    private final TriageService triageService;
    private final BlogRepository blogRepository;
    private final IngestionOrchestrator ingestionOrchestrator;
    private final MediaBackfillService mediaBackfillService;
    private final TopicService topicService;
    private final AzDateFormatter azDateFormatter;
    private final PostLinkService postLinkService;
    private final ExternalLinkCheckService externalLinkCheckService;
    private final AdminJobCoordinator adminJobCoordinator;

    public AdminTriageController(TriageService triageService,
                                 BlogRepository blogRepository,
                                 IngestionOrchestrator ingestionOrchestrator,
                                 MediaBackfillService mediaBackfillService,
                                 TopicService topicService,
                                 AzDateFormatter azDateFormatter,
                                 PostLinkService postLinkService,
                                 ExternalLinkCheckService externalLinkCheckService,
                                 AdminJobCoordinator adminJobCoordinator) {
        this.postLinkService = postLinkService;
        this.externalLinkCheckService = externalLinkCheckService;
        this.adminJobCoordinator = adminJobCoordinator;
        this.triageService = triageService;
        this.blogRepository = blogRepository;
        this.ingestionOrchestrator = ingestionOrchestrator;
        this.mediaBackfillService = mediaBackfillService;
        this.topicService = topicService;
        this.azDateFormatter = azDateFormatter;
    }

    @ModelAttribute("azDates")
    public AzDateFormatter azDates() {
        return azDateFormatter;
    }

    @GetMapping("/login")
    public String login(Authentication authentication, Model model) {
        if (AdminSecurity.isAdmin(authentication)) {
            return "redirect:/admin/triage";
        }
        model.addAttribute("activeMode", "login");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("activeAuthor", "");
        model.addAttribute("query", "");
        model.addAttribute("pageMeta", PageMeta.noIndex("Redaksiya girişi — azblog"));
        return "admin/login";
    }

    @GetMapping("/triage")
    public String triage(@RequestParam(name = "status", defaultValue = "PENDING") CurationStatus status,
                         @RequestParam(name = "author", required = false) String author,
                         @RequestParam(name = "page", defaultValue = "1") int page,
                         Model model) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        FeedPage<TriagePostView> triagePage = triageService.getPostsPage(status, cleanAuthor, page);
        List<TriagePostView> posts = triagePage.posts();
        model.addAttribute("triagePage", triagePage);
        model.addAttribute("posts", posts);
        model.addAttribute("allTopics", topicService.getAllTopics());
        model.addAttribute("manualTopicPostIds", posts.stream()
                .filter(TriagePostView::manualTopics)
                .map(TriagePostView::id)
                .collect(Collectors.toSet()));
        model.addAttribute("activeStatus", status);
        model.addAttribute("activeAuthor", cleanAuthor != null ? cleanAuthor : "");
        model.addAttribute("authorOptions", triageService.getAuthorsWithCounts(status));
        model.addAttribute("statusCounts", triageService.getStatusCounts(cleanAuthor));
        Map<Long, Long> blogPostCounts = triageService.getPostCountsByBlog();
        List<Blog> orderedBlogs = blogRepository.findAllByOrderByNameAsc().stream()
                .sorted(Comparator
                        .comparing((Blog b) -> b.getLastCrawledAt() != null)
                        .thenComparing(b -> b.getLastCrawledAt() == null && blogPostCounts.getOrDefault(b.getId(), 0L) > 0)
                        .thenComparing(Blog::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        long uncrawledBlogCount = orderedBlogs.stream()
                .filter(b -> b.getLastCrawledAt() == null)
                .count();
        model.addAttribute("blogs", orderedBlogs);
        model.addAttribute("blogPostCounts", blogPostCounts);
        model.addAttribute("uncrawledBlogCount", uncrawledBlogCount);
        model.addAttribute("adminJobs", adminJobCoordinator.getRecentJobs());
        model.addAttribute("activeMode", "");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("query", "");
        model.addAttribute("pageMeta", PageMeta.noIndex("Redaksiya Triage — azblog"));
        return "admin/triage";
    }

    @PostMapping("/ingest-all")
    public String ingestAll(RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "ingest-all",
                "Bütün mənbələrdən yazı çəkilişi",
                () -> {
                    List<IngestionResult> results = ingestionOrchestrator.ingestAll();
                    return results.stream()
                            .map(r -> r.isSuccess()
                                    ? String.format("%s: +%d yeni (oxundu: %d)", r.blogName(), r.savedCount(), r.fetchedCount())
                                    : String.format("%s: XƏTA (%s)", r.blogName(), r.errorMessage()))
                            .collect(Collectors.joining(" · "));
                },
                redirectAttributes
        );
    }

    @PostMapping("/ingest/{blogId}")
    public String ingestBlog(@PathVariable("blogId") Long blogId,
                             @RequestParam(name = "all", defaultValue = "false") boolean fetchAll,
                             @RequestParam(name = "limit", required = false) Integer limit,
                             RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "ingest-blog:" + blogId,
                "Mənbə #" + blogId + " yazı çəkilişi",
                () -> {
                    IngestionResult result;
                    if (fetchAll) {
                        result = ingestionOrchestrator.ingestBlog(blogId, 0);
                    } else if (limit != null && limit > 0) {
                        result = ingestionOrchestrator.ingestBlog(blogId, limit);
                    } else {
                        result = ingestionOrchestrator.ingestBlog(blogId);
                    }
                    return result.isSuccess()
                            ? (result.upgradedCount() > 0
                                ? String.format("%s yeniləndi: %d yeni yazı əlavə edildi, %d yarımçıq yazı bərpa edildi (oxundu: %d, dublikat: %d, xəta: %d).",
                                        result.blogName(), result.savedCount(), result.upgradedCount(),
                                        result.fetchedCount(), result.skippedDuplicateCount(), result.failedPostCount())
                                : String.format("%s yeniləndi: %d yeni yazı əlavə edildi (oxundu: %d, dublikat: %d, xəta: %d).",
                                        result.blogName(), result.savedCount(), result.fetchedCount(),
                                        result.skippedDuplicateCount(), result.failedPostCount()))
                            : String.format("%s yenilənərkən xəta baş verdi: %s", result.blogName(), result.errorMessage());
                },
                redirectAttributes
        );
    }

    @PostMapping("/links/resolve")
    public String resolveLinks(RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "links-resolve",
                "Daxili keçidlərin yenilənməsi",
                () -> {
                    PostLinkService.ResolveSummary s = postLinkService.resolveAll();
                    return String.format("%d yazı, %d keçid, %d-i daxili (azblog).", s.posts(), s.links(), s.internal());
                },
                redirectAttributes
        );
    }

    @PostMapping("/links/check-external")
    public String checkExternalLinks(@RequestParam(name = "limit", defaultValue = "200") int limit,
                                     RedirectAttributes redirectAttributes) {
        int boundedLimit = Math.max(1, Math.min(limit, 2000));
        return submitAsyncJob(
                "links-check-external",
                "Xarici keçidlərin yoxlanması (limit=" + boundedLimit + ")",
                () -> {
                    ExternalLinkCheckService.CheckSummary s = externalLinkCheckService.checkPending(boundedLimit);
                    return String.format("%d yoxlandı, %d işləkdir, %d daxiliyə yüksəldildi, %d Wayback ilə bərpa edildi, %d arxivsiz ölü, %d keçildi.",
                            s.checked(), s.live(), s.upgradedInternal(), s.rescued(), s.deadUnarchived(), s.skipped());
                },
                redirectAttributes
        );
    }

    @PostMapping("/triage/refresh-metadata")
    public String refreshMetadata(RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "refresh-metadata",
                "Mövzu və müəlliflərin yenilənməsi",
                () -> {
                    int updated = ingestionOrchestrator.refreshExistingMetadata();
                    return updated + " yazı yeniləndi.";
                },
                redirectAttributes
        );
    }

    @PostMapping("/media/backfill/{blogId}")
    public String backfillBlogMedia(@PathVariable("blogId") Long blogId,
                                    @RequestParam(name = "reExtract", defaultValue = "true") boolean reExtract,
                                    @RequestParam(name = "publishedOnly", defaultValue = "true") boolean publishedOnly,
                                    @RequestParam(name = "limit", defaultValue = "0") int limit,
                                    @RequestParam(name = "forceReExtract", defaultValue = "false") boolean forceReExtract,
                                    @RequestParam(name = "retryFailed", defaultValue = "true") boolean retryFailed,
                                    RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "media-backfill:" + blogId,
                "Mənbə #" + blogId + " şəkil bərpası",
                () -> {
                    MediaBackfillService.BackfillSummary summary = mediaBackfillService.backfillBlog(
                            blogId, reExtract, publishedOnly, limit, forceReExtract, retryFailed);
                    return String.format("%s: %d yazı yoxlandı, %d şəkil saxlandı, %d xəta.",
                            summary.blogName(), summary.processedPosts(), summary.storedImages(), summary.failedImages());
                },
                redirectAttributes
        );
    }

    @PostMapping("/media/backfill-videos/{blogId}")
    public String backfillBlogVideos(@PathVariable("blogId") Long blogId,
                                     @RequestParam(name = "limit", defaultValue = "0") int limit,
                                     RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "video-backfill:" + blogId,
                "Mənbə #" + blogId + " video bərpası",
                () -> {
                    MediaBackfillService.VideoBackfillSummary summary = mediaBackfillService.backfillVideoEmbedsForBlog(blogId, limit);
                    return String.format("%s: %d yazı skan edildi, %d yazıda %d embed bərpa edildi.",
                            summary.blogName(), summary.scannedPosts(), summary.updatedPosts(), summary.videosFound());
                },
                redirectAttributes
        );
    }

    @PostMapping("/media/backfill-all")
    public String backfillAllMedia(@RequestParam(name = "reExtract", defaultValue = "true") boolean reExtract,
                                   @RequestParam(name = "publishedOnly", defaultValue = "true") boolean publishedOnly,
                                   @RequestParam(name = "forceReExtract", defaultValue = "false") boolean forceReExtract,
                                   @RequestParam(name = "retryFailed", defaultValue = "true") boolean retryFailed,
                                   RedirectAttributes redirectAttributes) {
        return submitAsyncJob(
                "media-backfill-all",
                "Bütün mənbələr üçün şəkil bərpası",
                () -> {
                    List<MediaBackfillService.BackfillSummary> summaries = mediaBackfillService.backfillAll(
                            reExtract, publishedOnly, forceReExtract, retryFailed);
                    return summaries.stream()
                            .map(s -> String.format("%s (+%d şəkil)", s.blogName(), s.storedImages()))
                            .collect(Collectors.joining(" · "));
                },
                redirectAttributes
        );
    }

    private String submitAsyncJob(String jobKey,
                                 String label,
                                 java.util.function.Supplier<String> task,
                                 RedirectAttributes redirectAttributes) {
        AdminJobCoordinator.SubmissionResult submission = adminJobCoordinator.submit(jobKey, label, task);
        String msg = submission.accepted()
                ? "Əməliyyat arxa planda başladıldı: " + label
                : "Bu əməliyyat artıq arxa planda icra olunur: " + label;
        redirectAttributes.addFlashAttribute("flashMessage", msg);
        return "redirect:/admin/triage";
    }

    @PostMapping("/triage/{id}/publish")
    public Object publish(@PathVariable("id") Long id,
                          @RequestParam(name = "curatorNote", required = false) String curatorNote,
                          @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                          @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                          @RequestParam(name = "returnPage", defaultValue = "1") int returnPage,
                          @RequestParam(name = "returnTo", required = false) String returnTo,
                          @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                          RedirectAttributes redirectAttributes) {
        return handleStatusChange(id, CurationStatus.PUBLISHED, "Dərc edildi: ",
                curatorNote, returnStatus, returnAuthor, returnPage, returnTo, requestedWith, redirectAttributes);
    }

    @PostMapping("/triage/{id}/feature")
    public Object feature(@PathVariable("id") Long id,
                          @RequestParam(name = "curatorNote", required = false) String curatorNote,
                          @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                          @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                          @RequestParam(name = "returnPage", defaultValue = "1") int returnPage,
                          @RequestParam(name = "returnTo", required = false) String returnTo,
                          @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                          RedirectAttributes redirectAttributes) {
        return handleStatusChange(id, CurationStatus.FEATURED, "Seçilmiş kimi dərc edildi: ",
                curatorNote, returnStatus, returnAuthor, returnPage, returnTo, requestedWith, redirectAttributes);
    }

    @PostMapping("/triage/{id}/reject")
    public Object reject(@PathVariable("id") Long id,
                         @RequestParam(name = "curatorNote", required = false) String curatorNote,
                         @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                         @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                         @RequestParam(name = "returnPage", defaultValue = "1") int returnPage,
                         @RequestParam(name = "returnTo", required = false) String returnTo,
                         @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                         RedirectAttributes redirectAttributes) {
        return handleStatusChange(id, CurationStatus.REJECTED, "Rədd edildi: ",
                curatorNote, returnStatus, returnAuthor, returnPage, returnTo, requestedWith, redirectAttributes);
    }

    private Object handleStatusChange(Long id,
                                      CurationStatus newStatus,
                                      String messagePrefix,
                                      String curatorNote,
                                      CurationStatus returnStatus,
                                      String returnAuthor,
                                      int returnPage,
                                      String returnTo,
                                      String requestedWith,
                                      RedirectAttributes redirectAttributes) {
        Optional<Long> nextPostId = "reader".equalsIgnoreCase(returnTo)
                ? triageService.findNextReadablePostId(returnStatus, returnAuthor, id)
                : Optional.empty();

        Post post = triageService.updateStatus(id, newStatus, curatorNote);
        String message = messagePrefix + post.getTitle();

        if (isAjax(requestedWith)) {
            Map<String, Long> counts = toStringKeyedCounts(triageService.getStatusCounts(returnAuthor));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("postId", post.getId());
            body.put("title", post.getTitle());
            body.put("newStatus", newStatus.name());
            body.put("message", message);
            body.put("statusCounts", counts);
            return ResponseEntity.ok(body);
        }

        if ("reader".equalsIgnoreCase(returnTo)) {
            if (nextPostId.isPresent()) {
                redirectAttributes.addFlashAttribute("flashMessage", message);
                return "redirect:" + buildReaderRedirectUrl(nextPostId.get(), returnStatus, returnAuthor, returnPage);
            }
            redirectAttributes.addFlashAttribute("flashMessage", message + " (növbədə başqa yerli nüsxə qalmadı)");
            return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor, returnPage);
        }

        redirectAttributes.addFlashAttribute("flashMessage", message);
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor, returnPage);
    }

    @PostMapping("/triage/{id}/topics")
    public Object updateTopics(@PathVariable("id") Long id,
                               @RequestParam(name = "topicSlugs", required = false) List<String> topicSlugs,
                               @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                               @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                               @RequestParam(name = "returnPage", defaultValue = "1") int returnPage,
                               @RequestParam(name = "returnTo", required = false) String returnTo,
                               @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                               RedirectAttributes redirectAttributes) {
        Post post = topicService.updateManualTopics(id, topicSlugs == null ? List.of() : topicSlugs);
        String message = "Mövzular yeniləndi: " + post.getTitle();
        if (isAjax(requestedWith)) {
            List<Topic> updated = topicService.getTopicsByPostIds(List.of(id)).getOrDefault(id, List.of());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("postId", post.getId());
            body.put("message", message);
            body.put("topics", updated.stream().map(Topic::getNameAz).toList());
            body.put("topicItems", updated.stream()
                    .map(t -> Map.of("slug", t.getSlug(), "nameAz", t.getNameAz()))
                    .toList());
            return ResponseEntity.ok(body);
        }
        redirectAttributes.addFlashAttribute("flashMessage", message);
        if ("reader".equalsIgnoreCase(returnTo)) {
            return "redirect:" + buildReaderRedirectUrl(id, returnStatus, returnAuthor, returnPage);
        }
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor, returnPage);
    }

    @PostMapping("/triage/{id}/tags")
    public Object updateTags(@PathVariable("id") Long id,
                             @RequestParam(name = "tags", required = false) String tags,
                             @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                             @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                             @RequestParam(name = "returnPage", defaultValue = "1") int returnPage,
                             @RequestParam(name = "returnTo", required = false) String returnTo,
                             @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                             RedirectAttributes redirectAttributes) {
        Post post = triageService.updateTags(id, tags);
        String message = "Teqlər yeniləndi: " + post.getTitle();
        if (isAjax(requestedWith)) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("postId", post.getId());
            body.put("message", message);
            body.put("tags", post.getTagList());
            return ResponseEntity.ok(body);
        }
        redirectAttributes.addFlashAttribute("flashMessage", message);
        if ("reader".equalsIgnoreCase(returnTo)) {
            return "redirect:" + buildReaderRedirectUrl(id, returnStatus, returnAuthor, returnPage);
        }
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor, returnPage);
    }

    @PostMapping("/triage/{id}/repair-media")
    public String repairPostMedia(@PathVariable("id") Long id,
                                  @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                                  @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                                  @RequestParam(name = "returnPage", defaultValue = "1") int returnPage,
                                  @RequestParam(name = "returnTo", required = false) String returnTo,
                                  RedirectAttributes redirectAttributes) {
        MediaBackfillService.PostRepairSummary summary = mediaBackfillService.repairPostMedia(id);
        redirectAttributes.addFlashAttribute("flashMessage",
                String.format("Media bərpa edildi (“%s”): %d şəkil, %d embed (%d xəta).",
                        summary.postTitle(), summary.storedImages(), summary.embedsFound(), summary.failedImages()));
        if ("reader".equalsIgnoreCase(returnTo)) {
            return "redirect:" + buildReaderRedirectUrl(id, returnStatus, returnAuthor, returnPage);
        }
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor, returnPage);
    }

    private boolean isAjax(String requestedWith) {
        return "XMLHttpRequest".equalsIgnoreCase(requestedWith);
    }

    private Map<String, Long> toStringKeyedCounts(Map<CurationStatus, Long> counts) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (CurationStatus st : CurationStatus.values()) {
            result.put(st.name(), counts.getOrDefault(st, 0L));
        }
        return result;
    }

    private String buildTriageRedirectUrl(CurationStatus status, String author, int page) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/admin/triage")
                .queryParam("status", status.name());
        if (author != null && !author.isBlank()) {
            builder.queryParam("author", author.trim());
        }
        if (page > 1) {
            builder.queryParam("page", page);
        }
        return builder.encode(StandardCharsets.UTF_8).toUriString();
    }

    private String buildReaderRedirectUrl(Long postId, CurationStatus status, String author, int page) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/posts/{id}")
                .queryParam("fromTriage", "1")
                .queryParam("status", status.name());
        if (author != null && !author.isBlank()) {
            builder.queryParam("author", author.trim());
        }
        if (page > 1) {
            builder.queryParam("page", page);
        }
        return builder.buildAndExpand(postId).encode(StandardCharsets.UTF_8).toUriString();
    }
}

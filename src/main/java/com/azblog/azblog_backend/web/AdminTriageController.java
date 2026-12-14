package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.ingestion.IngestionOrchestrator;
import com.azblog.azblog_backend.ingestion.IngestionResult;
import com.azblog.azblog_backend.link.ExternalLinkCheckService;
import com.azblog.azblog_backend.link.PostLinkService;
import com.azblog.azblog_backend.media.MediaBackfillService;
import com.azblog.azblog_backend.post.CurationStatus;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.topic.TopicService;
import com.azblog.azblog_backend.triage.TriageService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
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

    public AdminTriageController(TriageService triageService,
                                 BlogRepository blogRepository,
                                 IngestionOrchestrator ingestionOrchestrator,
                                 MediaBackfillService mediaBackfillService,
                                 TopicService topicService,
                                 AzDateFormatter azDateFormatter,
                                 PostLinkService postLinkService,
                                 ExternalLinkCheckService externalLinkCheckService) {
        this.postLinkService = postLinkService;
        this.externalLinkCheckService = externalLinkCheckService;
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

    @GetMapping("/triage")
    public String triage(@RequestParam(name = "status", defaultValue = "PENDING") CurationStatus status,
                         @RequestParam(name = "author", required = false) String author,
                         Model model) {
        String cleanAuthor = author != null && !author.isBlank() ? author.trim() : null;
        List<Post> posts = triageService.getPostsByStatusAndAuthor(status, cleanAuthor);
        model.addAttribute("posts", posts);
        model.addAttribute("allTopics", topicService.getAllTopics());
        model.addAttribute("manualTopicPostIds", triageService.getManualTopicPostIds(posts));
        model.addAttribute("activeStatus", status);
        model.addAttribute("activeAuthor", cleanAuthor != null ? cleanAuthor : "");
        model.addAttribute("authorOptions", triageService.getAuthorsWithCounts());
        model.addAttribute("statusCounts", triageService.getStatusCounts(cleanAuthor));
        model.addAttribute("blogs", blogRepository.findAllByOrderByNameAsc());
        model.addAttribute("activeMode", "");
        model.addAttribute("activeSource", "");
        model.addAttribute("activeTopic", "");
        model.addAttribute("query", "");
        return "admin/triage";
    }

    @PostMapping("/ingest-all")
    public String ingestAll(RedirectAttributes redirectAttributes) {
        List<IngestionResult> results = ingestionOrchestrator.ingestAll();
        postLinkService.resolveAll();
        String summary = results.stream()
                .map(r -> r.isSuccess()
                        ? String.format("%s: +%d yeni (oxundu: %d)", r.blogName(), r.savedCount(), r.fetchedCount())
                        : String.format("%s: XƏTA (%s)", r.blogName(), r.errorMessage()))
                .collect(Collectors.joining(" · "));
        redirectAttributes.addFlashAttribute("flashMessage", "Mənbə yeniləndi — " + summary);
        return "redirect:/admin/triage";
    }

    @PostMapping("/ingest/{blogId}")
    public String ingestBlog(@PathVariable("blogId") Long blogId,
                             @RequestParam(name = "all", defaultValue = "false") boolean fetchAll,
                             @RequestParam(name = "limit", required = false) Integer limit,
                             RedirectAttributes redirectAttributes) {
        IngestionResult result;
        if (fetchAll) {
            result = ingestionOrchestrator.ingestBlog(blogId, 0);
        } else if (limit != null && limit > 0) {
            result = ingestionOrchestrator.ingestBlog(blogId, limit);
        } else {
            result = ingestionOrchestrator.ingestBlog(blogId);
        }
        postLinkService.resolveAll();
        String msg = result.isSuccess()
                ? String.format("%s yeniləndi: %d yeni yazı əlavə edildi (oxundu: %d, dublikat: %d).",
                        result.blogName(), result.savedCount(), result.fetchedCount(), result.skippedDuplicateCount())
                : String.format("%s yenilənərkən xəta baş verdi: %s", result.blogName(), result.errorMessage());
        redirectAttributes.addFlashAttribute("flashMessage", msg);
        return "redirect:/admin/triage";
    }

    @PostMapping("/links/resolve")
    public String resolveLinks(RedirectAttributes redirectAttributes) {
        PostLinkService.ResolveSummary s = postLinkService.resolveAll();
        redirectAttributes.addFlashAttribute("flashMessage", String.format(
                "Keçidlər yeniləndi: %d yazı, %d keçid, %d-i daxili (azblog).", s.posts(), s.links(), s.internal()));
        return "redirect:/admin/triage";
    }

    @PostMapping("/links/check-external")
    public String checkExternalLinks(@RequestParam(name = "limit", defaultValue = "200") int limit,
                                     RedirectAttributes redirectAttributes) {
        ExternalLinkCheckService.CheckSummary s = externalLinkCheckService.checkPending(Math.max(1, Math.min(limit, 2000)));
        redirectAttributes.addFlashAttribute("flashMessage", String.format(
                "Xarici keçidlər yoxlandı: %d yoxlandı, %d işləkdir, %d daxiliyə yüksəldildi, %d Wayback ilə bərpa edildi, %d arxivsiz ölü, %d keçildi.",
                s.checked(), s.live(), s.upgradedInternal(), s.rescued(), s.deadUnarchived(), s.skipped()));
        return "redirect:/admin/triage";
    }

    @PostMapping("/triage/refresh-metadata")
    public String refreshMetadata(RedirectAttributes redirectAttributes) {
        int updated = ingestionOrchestrator.refreshExistingMetadata();
        redirectAttributes.addFlashAttribute("flashMessage",
                "Mövcud yazılar yenidən qiymətləndirildi (" + updated + " yazı yeniləndi).");
        return "redirect:/admin/triage";
    }

    @PostMapping("/media/backfill/{blogId}")
    public String backfillBlogMedia(@PathVariable("blogId") Long blogId,
                                    @RequestParam(name = "reExtract", defaultValue = "true") boolean reExtract,
                                    @RequestParam(name = "publishedOnly", defaultValue = "true") boolean publishedOnly,
                                    @RequestParam(name = "limit", defaultValue = "0") int limit,
                                    @RequestParam(name = "forceReExtract", defaultValue = "false") boolean forceReExtract,
                                    @RequestParam(name = "retryFailed", defaultValue = "true") boolean retryFailed,
                                    RedirectAttributes redirectAttributes) {
        MediaBackfillService.BackfillSummary summary = mediaBackfillService.backfillBlog(
                blogId, reExtract, publishedOnly, limit, forceReExtract, retryFailed);
        redirectAttributes.addFlashAttribute("flashMessage",
                String.format("%s şəkilləri bərpa edildi: %d yazı yoxlandı, %d şəkil saxlandı, %d xəta.",
                        summary.blogName(), summary.processedPosts(), summary.storedImages(), summary.failedImages()));
        return "redirect:/admin/triage";
    }

    @PostMapping("/media/backfill-all")
    public String backfillAllMedia(@RequestParam(name = "reExtract", defaultValue = "true") boolean reExtract,
                                   @RequestParam(name = "publishedOnly", defaultValue = "true") boolean publishedOnly,
                                   @RequestParam(name = "forceReExtract", defaultValue = "false") boolean forceReExtract,
                                   @RequestParam(name = "retryFailed", defaultValue = "true") boolean retryFailed,
                                   RedirectAttributes redirectAttributes) {
        List<MediaBackfillService.BackfillSummary> summaries = mediaBackfillService.backfillAll(
                reExtract, publishedOnly, forceReExtract, retryFailed);
        String msg = summaries.stream()
                .map(s -> String.format("%s (+%d şəkil)", s.blogName(), s.storedImages()))
                .collect(Collectors.joining(" · "));
        redirectAttributes.addFlashAttribute("flashMessage", "Şəkil bərpası tamamlandı — " + msg);
        return "redirect:/admin/triage";
    }

    @PostMapping("/triage/{id}/publish")
    public String publish(@PathVariable("id") Long id,
                          @RequestParam(name = "curatorNote", required = false) String curatorNote,
                          @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                          @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                          RedirectAttributes redirectAttributes) {
        Post post = triageService.updateStatus(id, CurationStatus.PUBLISHED, curatorNote);
        redirectAttributes.addFlashAttribute("flashMessage", "Dərc edildi: " + post.getTitle());
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor);
    }

    @PostMapping("/triage/{id}/feature")
    public String feature(@PathVariable("id") Long id,
                          @RequestParam(name = "curatorNote", required = false) String curatorNote,
                          @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                          @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                          RedirectAttributes redirectAttributes) {
        Post post = triageService.updateStatus(id, CurationStatus.FEATURED, curatorNote);
        redirectAttributes.addFlashAttribute("flashMessage", "Seçilmiş kimi dərc edildi: " + post.getTitle());
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor);
    }

    @PostMapping("/triage/{id}/reject")
    public String reject(@PathVariable("id") Long id,
                         @RequestParam(name = "curatorNote", required = false) String curatorNote,
                         @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                         @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                         RedirectAttributes redirectAttributes) {
        Post post = triageService.updateStatus(id, CurationStatus.REJECTED, curatorNote);
        redirectAttributes.addFlashAttribute("flashMessage", "Rədd edildi: " + post.getTitle());
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor);
    }

    @PostMapping("/triage/{id}/topics")
    public String updateTopics(@PathVariable("id") Long id,
                               @RequestParam(name = "topicSlugs", required = false) List<String> topicSlugs,
                               @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                               @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                               RedirectAttributes redirectAttributes) {
        Post post = topicService.updateManualTopics(id, topicSlugs == null ? List.of() : topicSlugs);
        redirectAttributes.addFlashAttribute("flashMessage", "Mövzular yeniləndi: " + post.getTitle());
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor);
    }

    @PostMapping("/triage/{id}/repair-media")
    public String repairPostMedia(@PathVariable("id") Long id,
                                  @RequestParam(name = "returnStatus", defaultValue = "PENDING") CurationStatus returnStatus,
                                  @RequestParam(name = "returnAuthor", required = false) String returnAuthor,
                                  RedirectAttributes redirectAttributes) {
        MediaBackfillService.PostRepairSummary summary = mediaBackfillService.repairPostMedia(id);
        redirectAttributes.addFlashAttribute("flashMessage",
                String.format("Şəkillər bərpa edildi (“%s”): %d şəkil saxlandı, %d xəta.",
                        summary.postTitle(), summary.storedImages(), summary.failedImages()));
        return "redirect:" + buildTriageRedirectUrl(returnStatus, returnAuthor);
    }

    private String buildTriageRedirectUrl(CurationStatus status, String author) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/admin/triage")
                .queryParam("status", status.name());
        if (author != null && !author.isBlank()) {
            builder.queryParam("author", author.trim());
        }
        return builder.encode(StandardCharsets.UTF_8).toUriString();
    }
}

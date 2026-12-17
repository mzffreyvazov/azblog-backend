package com.azblog.azblog_backend.link;

import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import com.azblog.azblog_backend.media.WaybackUrlResolver;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.LinkRewrite;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Extracts links from mirrored post bodies, matches them against posts and blogs already in azblog
 * (offline, idempotent), and produces render-time rewrites.
 */
@Service
public class PostLinkService {

    private static final Logger log = LoggerFactory.getLogger(PostLinkService.class);
    public static final String WAYBACK_TITLE = "Arxiv nüsxəsi (Wayback Machine)";

    private final PostLinkRepository linkRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final MarkdownRendererService markdownRenderer;

    public PostLinkService(PostLinkRepository linkRepository,
                           ArchivedBodyRepository archivedBodyRepository,
                           MarkdownRendererService markdownRenderer) {
        this.linkRepository = linkRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.markdownRenderer = markdownRenderer;
    }

    /** Lookup keyed by {@link #linkKey(String)}. */
    public static final class LinkIndex {
        private final Map<String, Long> posts = new HashMap<>();
        private final Map<String, Long> blogs = new HashMap<>();
        private final Map<String, Long> blogsByHost = new HashMap<>();

        public void addPost(long id, String canonicalUrl, String waybackUrl) {
            String key = linkKey(canonicalUrl);
            if (!key.isEmpty()) {
                posts.putIfAbsent(key, id);
            }
            String wbKey = linkKey(waybackUrl);
            if (!wbKey.isEmpty()) {
                posts.putIfAbsent(wbKey, id);
            }
        }

        public void addBlog(long id, String baseUrl) {
            String key = linkKey(baseUrl);
            if (!key.isEmpty()) {
                blogs.putIfAbsent(key, id);
                String host = hostOfKey(key);
                if (!host.isEmpty()) {
                    blogsByHost.putIfAbsent(host, id);
                }
            }
        }

        public Long postFor(String key) {
            return posts.get(key);
        }

        public Long blogFor(String key) {
            Long exact = blogs.get(key);
            if (exact != null) {
                return exact;
            }
            // Match /tag/..., /category/..., /author/... archive taxonomy links on ingested blogs
            int slash = key.indexOf('/');
            if (slash > 0) {
                String path = key.substring(slash);
                if (path.startsWith("/tag/") || path.startsWith("/category/") || path.startsWith("/author/")) {
                    return blogsByHost.get(key.substring(0, slash));
                }
            }
            return null;
        }

        private static String hostOfKey(String key) {
            int slash = key.indexOf('/');
            return slash > 0 ? key.substring(0, slash) : key;
        }
    }

    /** Wayback prefix stripped, then host/path dedup key (http/https, www, blogspot ccTLD, slash, fragment). */
    public static String linkKey(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        return UrlNormalizer.dedupKey(WaybackUrlResolver.stripWaybackPrefix(url));
    }

    public LinkIndex buildIndex() {
        LinkIndex index = new LinkIndex();
        linkRepository.findAllLinkablePosts().forEach(p -> index.addPost(p.id(), p.canonicalUrl(), p.waybackUrl()));
        linkRepository.findAllBlogTargets().forEach(b -> index.addBlog(b.id(), b.baseUrl()));
        return index;
    }

    /** Extracts and resolves all links of one body. Self-links are dropped. */
    public List<PostLinkRepository.ResolvedLink> resolveBody(long postId, String markdown, LinkIndex index) {
        Map<String, PostLinkRepository.ResolvedLink> byKey = new LinkedHashMap<>();
        for (String href : markdownRenderer.extractHttpLinks(markdown)) {
            String original = WaybackUrlResolver.stripWaybackPrefix(href);
            String key = linkKey(href);
            if (key.isEmpty() || byKey.containsKey(key)) {
                continue;
            }
            Long targetPost = index.postFor(key);
            if (targetPost != null && targetPost == postId) {
                continue;
            }
            Long targetBlog = targetPost == null ? index.blogFor(key) : null;
            byKey.put(key, new PostLinkRepository.ResolvedLink(original, key, targetPost, targetBlog));
        }
        return new ArrayList<>(byKey.values());
    }

    private static final int BODY_BATCH_SIZE = 200;

    /** Re-resolves links for every mirrored body. Safe to run repeatedly (e.g. after onboarding new blogs). */
    public ResolveSummary resolveAll() {
        LinkIndex index = buildIndex();
        List<Long> allPostIds = linkRepository.findPostIdsWithArchivedBody();
        int posts = 0;
        int links = 0;
        int internal = 0;
        for (int start = 0; start < allPostIds.size(); start += BODY_BATCH_SIZE) {
            List<Long> chunk = allPostIds.subList(start, Math.min(start + BODY_BATCH_SIZE, allPostIds.size()));
            Map<Long, String> markdownByPostId = new HashMap<>(chunk.size() * 2);
            for (ArchivedBody body : archivedBodyRepository.findAllById(chunk)) {
                markdownByPostId.put(body.getPostId(), body.getBodyMarkdown());
            }
            for (Long postId : chunk) {
                String markdown = markdownByPostId.get(postId);
                List<PostLinkRepository.ResolvedLink> resolved = resolveBody(postId, markdown, index);
                linkRepository.replaceLinks(postId, resolved);
                posts++;
                links += resolved.size();
                internal += (int) resolved.stream()
                        .filter(l -> l.targetPostId() != null || l.targetBlogId() != null).count();
            }
        }
        log.info("Cross-link resolution: {} posts, {} links, {} internal", posts, links, internal);
        return new ResolveSummary(posts, links, internal);
    }

    public record ResolveSummary(int posts, int links, int internal) {
    }

    /** Builds the per-post rewriter used by the Markdown renderer. */
    public Function<String, LinkRewrite> rewriterFor(long postId) {
        Map<String, PostLinkRepository.LinkView> views = new HashMap<>();
        for (PostLinkRepository.LinkView v : linkRepository.findLinkViews(postId)) {
            views.put(v.normalizedUrl(), v);
        }
        return href -> rewrite(views.get(linkKey(href)), href);
    }

    static LinkRewrite rewrite(PostLinkRepository.LinkView view, String href) {
        if (view == null) {
            return null;
        }
        if (view.targetPostId() != null && view.targetReadable()) {
            return new LinkRewrite("/posts/" + view.targetPostId(), true, null, null);
        }
        if (view.targetPostId() == null && view.targetBlogSlug() != null) {
            String blogHref = buildBlogArchiveHref(view.targetBlogSlug(), view.normalizedUrl());
            return new LinkRewrite(blogHref, true, null, null);
        }
        if (view.targetPostId() != null) {
            return null; // matched a post that is external-hosted or unpublished: keep original URL
        }
        if ("WAYBACK_RESCUED".equals(view.status()) && view.waybackUrl() != null) {
            return new LinkRewrite(view.waybackUrl(), false,
                    WAYBACK_TITLE + " · " + view.originalUrl(), "link-wayback");
        }
        if ("DEAD_UNARCHIVED".equals(view.status())) {
            return new LinkRewrite(href, false, "Bu keçid artıq əlçatan deyil", "link-dead");
        }
        return null;
    }

    private static String buildBlogArchiveHref(String blogSlug, String normalizedUrl) {
        if (normalizedUrl != null) {
            int slash = normalizedUrl.indexOf('/');
            if (slash > 0) {
                String path = normalizedUrl.substring(slash);
                if (path.startsWith("/tag/") || path.startsWith("/category/")) {
                    String[] parts = path.split("/");
                    for (int i = parts.length - 1; i >= 0; i--) {
                        if (!parts[i].isBlank() && !parts[i].equals("tag") && !parts[i].equals("category")) {
                            String term = parts[i].replace('-', ' ').trim();
                            if (!term.isEmpty()) {
                                return "/?source=" + blogSlug + "&q=" + URLEncoder.encode(term, StandardCharsets.UTF_8);
                            }
                        }
                    }
                }
            }
        }
        return "/?source=" + blogSlug;
    }
}

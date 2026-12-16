package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.ExtractionConfig;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.azblog.azblog_backend.media.WaybackUrlResolver;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.html2md.converter.FlexmarkHtmlConverter;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.ast.NodeVisitor;
import com.vladsch.flexmark.util.ast.VisitHandler;
import net.dankito.readability4j.Article;
import net.dankito.readability4j.Readability4J;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Extracts clean article content using Readability4J + Jsoup and converts archival HTML to Markdown.
 */
@Component
public class ContentExtractor {

    private static final int EXCERPT_MAX_CHARS = 220;
    private static final int MIN_READABILITY_CHARS = 80;
    private static final int MIN_EXPLICIT_SELECTOR_CHARS = 15;
    private static final Pattern YOAST_BOILERPLATE = Pattern.compile(
            "The post .* appeared first on .*", Pattern.CASE_INSENSITIVE);
    private static final Pattern MULTI_NEWLINES = Pattern.compile("\\n{3,}");
    private static final Pattern STANDALONE_BR_LINE = Pattern.compile("(?m)^\\s*<br\\s*/?>\\s*$");
    private static final Pattern AZ_DIACRITIC = Pattern.compile("[əğşçöüıƏĞŞÇÖÜİ]");
    private static final Set<String> GENERIC_AUTHORS = Set.of(
            "admin", "administrator", "unknown", "anonymous", "author", "user", "blogger", "editor", "briadmin"
    );
    private static final List<String> FALLBACK_SELECTORS = List.of(
            "#Blog1 .post-body",
            "div.post-body[id^='post-body-']",
            "article div.entry-content",
            "div.entry-content",
            "div.post-content",
            "div.post div.main",
            "div.post-body",
            "article",
            "div.main",
            "main"
    );

    private static final Pattern DIRECT_IMAGE_HREF = Pattern.compile(
            ".*\\.(?:jpg|jpeg|png|gif|webp|avif)(?:\\?.*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Set<String> INLINE_BASE64_IMAGE_MIMES = Set.of(
            "image/png", "image/jpeg", "image/jpg", "image/gif", "image/webp", "image/avif"
    );
    private static final int MIN_INLINE_BASE64_CHARS = 256;
    private static final String VIDEO_TOKEN_PREFIX = "AZBLOGVIDEOTOKEN";
    private static final Pattern VIDEO_TOKEN_PATTERN = Pattern.compile(
            "AZBLOGVIDEOTOKEN:(youtube|vimeo|dailymotion):([A-Za-z0-9_\\\\-]{5,32}):AZBLOGVIDEOTOKEN"
    );

    private final FlexmarkHtmlConverter htmlToMdConverter;
    private final Parser markdownParser;

    public ContentExtractor() {
        this.htmlToMdConverter = FlexmarkHtmlConverter.builder().build();
        this.markdownParser = Parser.builder().build();
    }

    public ExtractedContent extractFromHtml(String url,
                                            String rawHtml,
                                            ExtractionConfig config,
                                            boolean stripImages) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return new ExtractedContent(null, "", "", "", 0);
        }

        Document doc = Jsoup.parse(rawHtml, url);
        removeBoilerplate(doc, stripImages);

        String articleTitle = null;
        String articleHtml = null;

        if (config != null && config.getContentSelector() != null && !config.getContentSelector().isBlank()) {
            Element custom = doc.selectFirst(config.getContentSelector());
            if (custom != null) {
                String customText = cleanText(custom.text());
                if (customText.length() >= MIN_EXPLICIT_SELECTOR_CHARS
                        || custom.selectFirst("img") != null
                        || custom.text().contains(VIDEO_TOKEN_PREFIX)) {
                    articleHtml = custom.html();
                }
            }
        }

        if (articleHtml == null) {
            Readability4J readability = new Readability4J(url, doc.outerHtml());
            Article article = readability.parse();
            if (article != null) {
                articleTitle = cleanText(article.getTitle());
                if (article.getContent() != null && !article.getContent().isBlank()) {
                    String candidateText = cleanText(Jsoup.parseBodyFragment(article.getContent()).text());
                    if (candidateText.length() >= MIN_READABILITY_CHARS || candidateText.contains(VIDEO_TOKEN_PREFIX)) {
                        articleHtml = article.getContent();
                    }
                }
            }
        }

        if (articleHtml == null || (!articleHtml.contains(VIDEO_TOKEN_PREFIX)
                && !articleHtml.toLowerCase(Locale.ROOT).contains("<img")
                && Jsoup.parseBodyFragment(articleHtml).text().trim().length() < MIN_EXPLICIT_SELECTOR_CHARS)) {
            for (String selector : FALLBACK_SELECTORS) {
                Element candidate = doc.selectFirst(selector);
                if (candidate != null) {
                    String candidateText = cleanText(candidate.text());
                    if (candidateText.length() >= MIN_READABILITY_CHARS
                            || candidateText.contains(VIDEO_TOKEN_PREFIX)
                            || (articleHtml == null && candidateText.length() >= MIN_EXPLICIT_SELECTOR_CHARS)) {
                        articleHtml = candidate.html();
                        break;
                    }
                }
            }
        }

        if (articleHtml == null) {
            articleHtml = "";
        }

        Document cleanFragment = Jsoup.parseBodyFragment(articleHtml, url);
        prepareImages(cleanFragment, url, stripImages);
        removeEmptyLinks(cleanFragment);
        normalizeExcessiveEmphasis(cleanFragment);
        Safelist safelist = stripImages
                ? Safelist.relaxed().removeTags("img")
                : Safelist.relaxed().addTags("figure", "figcaption").addProtocols("img", "src", "data");
        String sanitizedArticleHtml = Jsoup.clean(
                cleanFragment.body().html(),
                url,
                safelist
        );

        String markdown = cleanMarkdown(htmlToMdConverter.convert(sanitizedArticleHtml));
        String plainText = cleanText(stripVideoTokens(cleanFragment.text()));
        String excerpt = buildExcerpt(plainText);
        int wordCount = countWords(plainText);

        return new ExtractedContent(articleTitle, markdown, plainText, excerpt, wordCount);
    }

    public ExtractedContent extractFromFragment(String baseUrl, String htmlFragment, boolean stripImages) {
        if (htmlFragment == null || htmlFragment.isBlank()) {
            return new ExtractedContent(null, "", "", "", 0);
        }
        Document doc = Jsoup.parseBodyFragment(htmlFragment, baseUrl);
        removeBoilerplate(doc, stripImages);
        prepareImages(doc, baseUrl, stripImages);
        removeEmptyLinks(doc);
        normalizeExcessiveEmphasis(doc);
        doc.select("p").forEach(p -> {
            if (YOAST_BOILERPLATE.matcher(cleanText(p.text())).matches()) {
                p.remove();
            }
        });
        String plainText = cleanText(stripVideoTokens(doc.text()));
        String markdown = cleanMarkdown(htmlToMdConverter.convert(doc.body().html()));
        return new ExtractedContent(null, markdown, plainText, buildExcerpt(plainText), countWords(plainText));
    }

    public String extractCoverImage(Document doc) {
        if (doc == null) {
            return null;
        }
        for (String selector : List.of(
                "meta[property=og:image]",
                "meta[name=og:image]",
                "meta[name=twitter:image]",
                "meta[property=twitter:image]"
        )) {
            Element meta = doc.selectFirst(selector);
            if (meta != null) {
                String candidate = meta.absUrl("content");
                if (candidate.isBlank()) {
                    candidate = meta.attr("content").trim();
                }
                candidate = WaybackUrlResolver.stripWaybackPrefix(candidate);
                if (isUsableImageUrl(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    public String extractFirstImageFromFragment(String htmlFragment) {
        if (htmlFragment == null || htmlFragment.isBlank()) {
            return null;
        }
        Document doc = Jsoup.parseBodyFragment(htmlFragment);
        for (Element img : doc.select("img")) {
            String src = pickBestImageSrc(img);
            if (src.startsWith("data:")) {
                continue;
            }
            src = WaybackUrlResolver.stripWaybackPrefix(src);
            if (isUsableImageUrl(src)) {
                return src;
            }
        }
        return null;
    }

    public String extractFirstImageFromMarkdown(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return null;
        }
        Node document = markdownParser.parse(markdown);
        String[] found = new String[1];
        NodeVisitor visitor = new NodeVisitor(
                new VisitHandler<>(Image.class, image -> {
                    if (found[0] == null) {
                        String url = image.getUrl().unescape();
                        if (isUsableImageUrl(url)) {
                            found[0] = url;
                        }
                    }
                })
        );
        visitor.visit(document);
        return found[0];
    }

    public boolean isInlineBase64ImageUri(String url) {
        return normalizeInlineBase64ImageUri(url) != null;
    }

    public String normalizeInlineBase64ImageUri(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() < MIN_INLINE_BASE64_CHARS + 20) {
            return null;
        }
        if (!trimmed.regionMatches(true, 0, "data:", 0, 5)) {
            return null;
        }
        int comma = trimmed.indexOf(',');
        if (comma <= 5 || comma > 80) {
            return null;
        }
        String header = trimmed.substring(5, comma).toLowerCase(Locale.ROOT).trim();
        int semicolon = header.indexOf(';');
        if (semicolon <= 0) {
            return null;
        }
        String mime = header.substring(0, semicolon).trim();
        if (!INLINE_BASE64_IMAGE_MIMES.contains(mime)) {
            return null;
        }
        boolean hasBase64 = false;
        for (String param : header.substring(semicolon + 1).split(";")) {
            if ("base64".equals(param.trim())) {
                hasBase64 = true;
                break;
            }
        }
        if (!hasBase64) {
            return null;
        }
        StringBuilder payload = new StringBuilder(trimmed.length() - comma - 1);
        for (int i = comma + 1; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=') {
                payload.append(c);
            } else {
                return null;
            }
        }
        if (payload.length() < MIN_INLINE_BASE64_CHARS) {
            return null;
        }
        return "data:" + mime + ";base64," + payload;
    }

    public boolean isUsableImageUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String lower = url.trim().toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        return !lower.contains("gravatar.com/blavatar")
                && !lower.contains("gravatar.com/avatar")
                && !lower.contains("stats.wordpress.com")
                && !lower.contains("pixel.wp.com")
                && !lower.contains("botd.gif")
                && !lower.contains("s.w.org")
                && !lower.contains("w.org/images/core/emoji")
                && !lower.contains("s0.wp.com")
                && !lower.contains("feeds.feedburner.com")
                && !lower.contains("doubleclick.net")
                && !lower.contains("googlesyndication")
                && !lower.contains("web.archive.org/_static/")
                && !lower.contains("spacer.gif")
                && !lower.contains("blank.gif")
                && !lower.contains("1x1")
                && !lower.contains("/smilies/")
                && !lower.contains("/emoticons/")
                && !lower.contains("favicon");
    }

    private void prepareImages(Document doc, String baseUrl, boolean stripImages) {
        if (stripImages) {
            doc.select("img, picture, div.wp-caption, figure, dl.gallery-item, dl.wp-caption").remove();
            return;
        }

        for (Element picture : doc.select("picture")) {
            Element img = picture.selectFirst("img");
            if (img != null) {
                picture.replaceWith(img);
            } else {
                picture.remove();
            }
        }

        for (Element container : doc.select("figure, div.wp-caption, dl.gallery-item, dl.wp-caption")) {
            Element img = container.selectFirst("img");
            if (img == null) {
                continue;
            }
            Element captionEl = container.selectFirst("figcaption, .wp-caption-text, dd");
            String caption = captionEl != null ? cleanText(captionEl.text()) : "";
            if (!caption.isBlank()) {
                if (img.attr("title").isBlank()) {
                    img.attr("title", caption);
                }
                if (img.attr("alt").isBlank()) {
                    img.attr("alt", caption);
                }
            }
            if (captionEl != null) {
                captionEl.remove();
            }
            Element dt = container.selectFirst("dt");
            if (dt != null) {
                dt.unwrap();
            }
            container.unwrap();
        }

        for (Element img : doc.select("img")) {
            if (isTinyTrackingAttr(img.attr("width")) || isTinyTrackingAttr(img.attr("height"))) {
                img.remove();
                continue;
            }
            String candidate = pickBestImageSrc(img);
            String resolved = resolveUrl(img, candidate, baseUrl);
            boolean inlineData = isInlineBase64ImageUri(resolved);
            if (!inlineData) {
                resolved = WaybackUrlResolver.stripWaybackPrefix(resolved);
                resolved = stripJetpackPendingParam(resolved);
            }
            if (!inlineData && !isUsableImageUrl(resolved)) {
                img.remove();
                continue;
            }
            img.attr("src", resolved);
            img.removeAttr("srcset");
            img.removeAttr("sizes");
            img.removeAttr("style");
            img.removeAttr("class");
            img.removeAttr("data-orig-file");
            img.removeAttr("data-src");
            img.removeAttr("data-lazy-src");
            img.removeAttr("loading");
            img.removeAttr("decoding");
            img.removeAttr("border");
        }

        for (Element link : doc.select("a[href]")) {
            Element img = link.selectFirst("img");
            if (img != null && link.childrenSize() == 1 && cleanText(link.text()).isEmpty()) {
                String href = WaybackUrlResolver.stripWaybackPrefix(resolveUrl(link, link.attr("href"), baseUrl));
                if (href != null && (DIRECT_IMAGE_HREF.matcher(href).matches()
                        || href.contains("bp.blogspot.com")
                        || href.contains("googleusercontent.com"))) {
                    link.replaceWith(img);
                }
            }
        }

        Set<String> blockContainers = Set.of("div", "body", "section", "article", "center");
        for (Element img : doc.select("img")) {
            Element parent = img.parent();
            Element mediaNode = (parent != null && "a".equals(parent.tagName())
                    && parent.childrenSize() == 1 && cleanText(parent.text()).isEmpty())
                    ? parent
                    : img;
            Element container = mediaNode.parent();
            if (container != null && blockContainers.contains(container.tagName())) {
                boolean containerOnlyHasMedia = cleanText(container.text()).isEmpty();
                boolean hasSiblingBlocks = container.selectFirst("p, h1, h2, h3, h4, h5, h6, ul, ol, blockquote, div") != null;
                if (containerOnlyHasMedia || hasSiblingBlocks) {
                    mediaNode.wrap("<p></p>");
                }
            }
        }
    }

    private String pickBestImageSrc(Element img) {
        for (String attr : List.of("data-orig-file", "data-src", "src", "data-lazy-src")) {
            String val = img.attr(attr).trim();
            if (val.isBlank()) {
                continue;
            }
            String lower = val.toLowerCase(Locale.ROOT);
            if (lower.startsWith("data:")) {
                continue;
            }
            if ("src".equals(attr) && (lower.contains("blank.gif") || lower.contains("spacer.gif"))) {
                continue;
            }
            return stripJetpackPendingParam(val);
        }
        for (String attr : List.of("src", "data-orig-file", "data-src", "data-lazy-src")) {
            String normalizedData = normalizeInlineBase64ImageUri(img.attr(attr));
            if (normalizedData != null) {
                return normalizedData;
            }
        }
        return "";
    }

    private String stripJetpackPendingParam(String url) {
        if (url == null || !url.contains("is-pending-load=")) {
            return url;
        }
        String cleaned = url.replaceAll("([?&])is-pending-load=[^&]*&?", "$1");
        if (cleaned.endsWith("?") || cleaned.endsWith("&")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned;
    }

    private String resolveUrl(Element el, String rawUrl, String baseUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String trimmed = rawUrl.trim();
        String inlineData = normalizeInlineBase64ImageUri(trimmed);
        if (inlineData != null) {
            return inlineData;
        }
        if (trimmed.startsWith("//")) {
            return "https:" + trimmed;
        }
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed;
        }
        try {
            if (baseUrl != null && !baseUrl.isBlank()) {
                return URI.create(baseUrl).resolve(trimmed).toString();
            }
        } catch (Exception ignored) {
        }
        return el.absUrl("src");
    }

    private boolean isTinyTrackingAttr(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String clean = value.trim().toLowerCase(Locale.ROOT).replace("px", "");
        return "0".equals(clean) || "1".equals(clean);
    }

    public String buildExcerpt(String text) {
        String cleaned = cleanText(text);
        if (cleaned.isEmpty()) {
            return "";
        }
        if (cleaned.length() <= EXCERPT_MAX_CHARS) {
            return cleaned;
        }
        int cut = cleaned.lastIndexOf(' ', EXCERPT_MAX_CHARS);
        if (cut < EXCERPT_MAX_CHARS / 2) {
            cut = EXCERPT_MAX_CHARS;
        }
        return cleaned.substring(0, cut).replaceAll("[,;:\\-\\s]+$", "") + "…";
    }

    public String cleanText(String input) {
        if (input == null) {
            return "";
        }
        return input.replace('\u00A0', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * Collapses bilingual duplicated author names (e.g. "Shalala Mammadova Şəlalə Məmmədova"
     * or "BRI Economic Team BAİ İqtisadi Qrupu") to the native Azerbaijani version.
     */
    public String normalizeAuthor(String rawAuthor) {
        String cleaned = cleanText(rawAuthor);
        if (cleaned.isEmpty()) {
            return "";
        }
        String[] tokens = cleaned.split("\\s+");
        if (tokens.length >= 2 && tokens.length % 2 == 0) {
            int half = tokens.length / 2;
            String firstHalf = joinTokens(tokens, 0, half);
            String secondHalf = joinTokens(tokens, half, tokens.length);

            if (firstHalf.equalsIgnoreCase(secondHalf)) {
                return secondHalf;
            }
            boolean firstHasAz = AZ_DIACRITIC.matcher(firstHalf).find();
            boolean secondHasAz = AZ_DIACRITIC.matcher(secondHalf).find();
            if (!firstHasAz && secondHasAz && bilingualNamesMatch(tokens, half, firstHalf, secondHalf)) {
                return secondHalf;
            }
            if (firstHasAz && !secondHasAz && bilingualNamesMatch(tokens, half, firstHalf, secondHalf)) {
                return firstHalf;
            }
            if (foldForAuthorMatch(firstHalf).equals(foldForAuthorMatch(secondHalf))) {
                return secondHalf;
            }
        }
        int baiIdx = cleaned.indexOf(" BAİ ");
        if (baiIdx > 0 && cleaned.startsWith("BRI ")) {
            return cleaned.substring(baiIdx + 1).trim();
        }
        return cleaned;
    }

    /**
     * Resolves a canonical post author using {@code blogAuthor} to collapse generic usernames
     * (e.g. {@code Admin}, {@code ilkinhajiyev}) and ASCII/diacritic variants.
     */
    public String resolveCanonicalAuthor(String rawAuthor, String blogAuthor) {
        String normalized = normalizeAuthor(rawAuthor);
        String normalizedBlog = normalizeAuthor(blogAuthor);
        if (normalizedBlog.isBlank()) {
            if (normalized.isBlank() || GENERIC_AUTHORS.contains(normalized.toLowerCase(Locale.ROOT))) {
                return "";
            }
            return normalized;
        }
        if (normalized.isBlank() || GENERIC_AUTHORS.contains(normalized.toLowerCase(Locale.ROOT))) {
            return normalizedBlog;
        }
        String foldedRaw = foldForAuthorMatch(normalized);
        String foldedBlog = foldForAuthorMatch(normalizedBlog);
        if (foldedRaw.equals(foldedBlog)) {
            return normalizedBlog;
        }
        if (!normalized.contains(" ")) {
            String[] blogTokens = normalizedBlog.toLowerCase(Locale.ROOT).split("\\s+");
            if (blogTokens.length > 0) {
                String foldedFirstToken = foldForAuthorMatch(blogTokens[0]);
                if (foldedFirstToken.length() >= 3 && foldedRaw.startsWith(foldedFirstToken)) {
                    return normalizedBlog;
                }
            }
        }
        return normalized;
    }

    private boolean bilingualNamesMatch(String[] tokens, int half, String firstHalf, String secondHalf) {
        if (half < 2) {
            return foldForAuthorMatch(firstHalf).equals(foldForAuthorMatch(secondHalf));
        }
        if (initialsMatch(tokens[0], tokens[half])
                && initialsMatch(tokens[half - 1], tokens[tokens.length - 1])) {
            return true;
        }
        return foldForAuthorMatch(tokens[half - 1]).equals(foldForAuthorMatch(tokens[tokens.length - 1]));
    }

    public boolean isGenericAuthor(String rawAuthor) {
        if (rawAuthor == null || rawAuthor.isBlank()) {
            return true;
        }
        return GENERIC_AUTHORS.contains(rawAuthor.trim().toLowerCase(Locale.ROOT));
    }

    public String authorMatchKey(String input) {
        return foldForAuthorMatch(input);
    }

    private String foldForAuthorMatch(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        String lower = input.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                continue;
            }
            sb.append(foldInitial(c));
        }
        return sb.toString();
    }

    private String joinTokens(String[] tokens, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) {
                sb.append(' ');
            }
            sb.append(tokens[i]);
        }
        return sb.toString();
    }

    private boolean initialsMatch(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return foldInitial(a.charAt(0)) == foldInitial(b.charAt(0));
    }

    private char foldInitial(char c) {
        return switch (Character.toLowerCase(c)) {
            case 'ə', 'a', 'e' -> 'e';
            case 'ğ', 'g', 'q' -> 'g';
            case 'ş', 's' -> 's';
            case 'ç', 'c', 'j' -> 'c';
            case 'ö', 'o' -> 'o';
            case 'ü', 'u' -> 'u';
            case 'ı', 'İ', 'i' -> 'i';
            default -> Character.toLowerCase(c);
        };
    }

    public int countWords(String plainText) {
        if (plainText == null || plainText.isBlank()) {
            return 0;
        }
        return plainText.trim().split("\\s+").length;
    }

    private void removeBoilerplate(Document doc, boolean stripImages) {
        // First strip surrounding page chrome/widgets so sidebar/comment video embeds aren't mistaken for article content.
        doc.select(
                "script, style, noscript, svg, form, nav, footer, aside, " +
                "#wm-ipp-base, #wm-ipp, #donato, .wpadvert, #jp-post-flair, .sharedaddy, " +
                ".robots-nocontent, #comments, .comments, ol.commentlist, #respond, .post-likes-widget, " +
                ".m-a-box-container, .molongui-authorship-box, .oceanwp-social-share, .entry-share, " +
                ".related-posts, #related-posts, #jp-relatedposts, .jp-relatedposts, .jetpack-likes-widget-wrapper, " +
                ".entry-footer, .post-navigation, .nav-links, #author-bio, .author-bio, " +
                "#right-sidebar, #left-sidebar, #secondary, .widget-area, " +
                ".PopularPosts, #PopularPosts1, .widget.PopularPosts, .FeaturedPost, #FeaturedPost1, .widget.FeaturedPost, " +
                "[id^='post-snippet-'], .post-snippet, .snippet-container, .snippet-fade, " +
                ".BlogArchive, #BlogArchive1, .widget.Label, .widget.Profile, .widget.BlogSearch, .widget.FollowByEmail, " +
                ".post-footer, .post-bottom, .post-labels, .post-share-buttons, .post-sharing, .sharing, " +
                ".share-buttons-container, .blog-pager, #blog-pager, .feed-links, .blog-feeds, .post-feeds, " +
                ".jump-link, .comments-content, .comment-form, .comment-thread, " +
                ".sidebar, #sidebar, .sidebar-container, #sidebar-wrapper, .sidebar-wrapper"
        ).remove();

        // Convert recognized video embeds (iframe, legacy Flash object/embed, standalone oEmbed watch URLs)
        // into safe text tokens BEFORE stripping unrecognized iframe/object/embed tags.
        prepareVideoEmbeds(doc);

        doc.select("iframe, object, embed").remove();
        if (stripImages) {
            doc.select("img, picture").remove();
        }
    }

    private void prepareVideoEmbeds(Document doc) {
        // 1. Modern <iframe src="...">
        for (Element iframe : doc.select("iframe")) {
            String src = iframe.attr("src").trim();
            if (src.isBlank()) {
                src = iframe.attr("data-src").trim();
            }
            VideoEmbed.parseUrl(src).ifPresentOrElse(
                    embed -> replaceWithVideoToken(iframe, embed),
                    iframe::remove
            );
        }

        // 2. Legacy 2007-2013 Blogger/WordPress <object> Flash players
        for (Element object : doc.select("object")) {
            VideoEmbed found = extractVideoFromObject(object);
            if (found != null) {
                replaceWithVideoToken(object, found);
            } else {
                object.remove();
            }
        }

        // 3. Standalone <embed src="..."> (outside <object>)
        for (Element embedEl : doc.select("embed")) {
            String src = embedEl.attr("src").trim();
            VideoEmbed.parseUrl(src).ifPresentOrElse(
                    embed -> replaceWithVideoToken(embedEl, embed),
                    embedEl::remove
            );
        }

        // 4. Standalone YouTube/Vimeo watch URLs on their own paragraph (WordPress oEmbed style)
        for (Element p : doc.select("p")) {
            if (p.selectFirst("img") != null) {
                continue;
            }
            String text = cleanText(p.text());
            if (text.isBlank()) {
                continue;
            }
            if (p.childrenSize() == 0) {
                VideoEmbed.parseUrl(text).ifPresent(embed -> p.text(encodeVideoToken(embed)));
            } else if (p.childrenSize() == 1 && "a".equals(p.child(0).tagName())) {
                Element a = p.child(0);
                String href = a.attr("href").trim();
                String linkText = cleanText(a.text());
                if (linkText.equals(text) && (linkText.startsWith("http://") || linkText.startsWith("https://")
                        || linkText.startsWith("www.") || linkText.startsWith("youtu.be"))) {
                    VideoEmbed.parseUrl(href).ifPresent(embed -> p.text(encodeVideoToken(embed)));
                }
            }
        }
    }

    private VideoEmbed extractVideoFromObject(Element object) {
        VideoEmbed fromData = VideoEmbed.parseUrl(object.attr("data")).orElse(null);
        if (fromData != null) {
            return fromData;
        }
        for (Element param : object.select("param")) {
            String name = param.attr("name").trim().toLowerCase(Locale.ROOT);
            if ("movie".equals(name) || "src".equals(name)) {
                VideoEmbed parsed = VideoEmbed.parseUrl(param.attr("value")).orElse(null);
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        for (Element nestedEmbed : object.select("embed")) {
            VideoEmbed parsed = VideoEmbed.parseUrl(nestedEmbed.attr("src")).orElse(null);
            if (parsed != null) {
                return parsed;
            }
        }
        return null;
    }

    private void replaceWithVideoToken(Element el, VideoEmbed embed) {
        Element p = new Element("p");
        p.text(encodeVideoToken(embed));
        el.replaceWith(p);
    }

    private String encodeVideoToken(VideoEmbed embed) {
        return VIDEO_TOKEN_PREFIX + ":" + embed.provider().key() + ":" + embed.videoId() + ":" + VIDEO_TOKEN_PREFIX;
    }

    private String restoreVideoDirectives(String markdown) {
        if (markdown == null || !markdown.contains(VIDEO_TOKEN_PREFIX)) {
            return markdown;
        }
        java.util.regex.Matcher matcher = VIDEO_TOKEN_PATTERN.matcher(markdown);
        StringBuilder sb = new StringBuilder(markdown.length());
        while (matcher.find()) {
            String providerKey = matcher.group(1);
            String rawId = matcher.group(2).replace("\\_", "_").replace("\\-", "-");
            String replacement = VideoEmbed.Provider.fromKey(providerKey)
                    .filter(p -> VideoEmbed.isValidId(p, rawId))
                    .map(p -> "\n\n" + new VideoEmbed(p, rawId).toDirective() + "\n\n")
                    .orElse("");
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private String stripVideoTokens(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String withoutTokens = VIDEO_TOKEN_PATTERN.matcher(text).replaceAll(" ");
        return VideoEmbed.stripDirectives(withoutTokens);
    }

    private void removeEmptyLinks(Document doc) {
        for (Element link : doc.select("a")) {
            if (cleanText(link.text()).isEmpty() && link.selectFirst("img") == null) {
                link.remove();
            }
        }
    }

    private void normalizeExcessiveEmphasis(Document doc) {
        int totalChars = nonWhitespaceLength(doc.body().text());
        if (totalChars < 120) {
            return;
        }

        Set<String> headingTags = Set.of("h1", "h2", "h3", "h4", "h5", "h6");
        int boldChars = 0;
        for (Element el : doc.select("strong, b")) {
            if (hasAncestorTag(el, Set.of("strong", "b")) || hasAncestorTag(el, headingTags)) {
                continue;
            }
            boldChars += nonWhitespaceLength(el.text());
        }
        if ((double) boldChars / totalChars >= 0.70) {
            for (Element el : doc.select("strong, b")) {
                if (!hasAncestorTag(el, headingTags)) {
                    el.unwrap();
                }
            }
        }

        Set<String> italicExempt = Set.of("h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "figcaption");
        int italicChars = 0;
        for (Element el : doc.select("em, i")) {
            if (hasAncestorTag(el, Set.of("em", "i")) || hasAncestorTag(el, italicExempt)) {
                continue;
            }
            italicChars += nonWhitespaceLength(el.text());
        }
        if ((double) italicChars / totalChars >= 0.85) {
            for (Element el : doc.select("em, i")) {
                if (!hasAncestorTag(el, italicExempt)) {
                    el.unwrap();
                }
            }
        }
    }

    private boolean hasAncestorTag(Element el, Set<String> tagNames) {
        for (Element parent : el.parents()) {
            if (tagNames.contains(parent.tagName())) {
                return true;
            }
        }
        return false;
    }

    private int nonWhitespaceLength(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                count++;
            }
        }
        return count;
    }

    private String cleanMarkdown(String markdown) {
        if (markdown == null) {
            return "";
        }
        String normalized = markdown
                .replace('\u00A0', ' ')
                .replace("\r\n", "\n");
        normalized = STANDALONE_BR_LINE.matcher(normalized).replaceAll("");
        normalized = restoreVideoDirectives(normalized);
        normalized = separateStandaloneImageLines(normalized);
        return MULTI_NEWLINES.matcher(normalized.trim()).replaceAll("\n\n");
    }

    private String separateStandaloneImageLines(String markdown) {
        String[] lines = markdown.split("\n", -1);
        if (lines.length < 2) {
            return markdown;
        }
        StringBuilder out = new StringBuilder(markdown.length() + 32);
        for (int i = 0; i < lines.length; i++) {
            out.append(lines[i]);
            if (i + 1 < lines.length) {
                out.append('\n');
                String nextTrimmed = lines[i + 1].trim();
                if (!nextTrimmed.isEmpty()
                        && !nextTrimmed.startsWith(":")
                        && !nextTrimmed.startsWith("{#")
                        && isStandaloneImageLine(lines[i])) {
                    out.append('\n');
                }
            }
        }
        return out.toString();
    }

    private boolean isStandaloneImageLine(String line) {
        String trimmed = line == null ? "" : line.trim();
        if (!trimmed.startsWith("![") && !trimmed.startsWith("[![")) {
            return false;
        }
        Node doc = markdownParser.parse(trimmed);
        Node firstBlock = doc.getFirstChild();
        if (firstBlock == null || firstBlock.getNext() != null) {
            return false;
        }
        Node child = firstBlock.getFirstChild();
        if (child == null || child.getNext() != null) {
            return false;
        }
        if (child instanceof Image) {
            return true;
        }
        return child instanceof com.vladsch.flexmark.ast.Link link
                && link.getFirstChild() instanceof Image
                && link.getFirstChild() == link.getLastChild();
    }

    public record ExtractedContent(
            String title,
            String markdown,
            String plainText,
            String excerpt,
            int wordCount
    ) {
    }
}

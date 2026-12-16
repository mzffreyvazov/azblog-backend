package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.media.MediaUrlResolver;
import com.azblog.azblog_backend.media.VideoEmbed;
import com.vladsch.flexmark.ext.autolink.AutolinkExtension;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.data.MutableDataSet;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Renders stored archival Markdown to sanitized HTML for the local reader route.
 */
@Service
public class MarkdownRendererService {

    private static final int MIN_EMPHASIS_NORMALIZE_CHARS = 120;
    private static final double BOLD_UNWRAP_RATIO = 0.70;
    private static final double ITALIC_UNWRAP_RATIO = 0.85;
    private static final Pattern GALLERY_ATTR_LINE = Pattern.compile("(?m)^[ \\t]*\\{#gallery-[^}]+\\}[ \\t]*$");
    private static final Pattern VIDEO_DIRECTIVE_LINE = Pattern.compile(
            "(?m)^[ \\t]*::video\\[(youtube|vimeo|dailymotion)]\\(([A-Za-z0-9_-]{5,12})\\)[ \\t]*$"
    );
    private static final Pattern VIDEO_RENDER_TOKEN = Pattern.compile(
            "^AZBLOGVIDEOSTART(youtube|vimeo|dailymotion)Z([A-Za-z0-9_-]{5,12})ZAZBLOGVIDEOEND$"
    );
    private static final Set<String> HEADING_TAGS = Set.of("h1", "h2", "h3", "h4", "h5", "h6");

    private static final Safelist READER_SAFELIST = Safelist.relaxed()
            .addTags("hr", "figure", "figcaption")
            .addAttributes("a", "target", "rel")
            .addAttributes("img", "src", "alt", "title", "loading")
            .preserveRelativeLinks(true);

    private final Parser parser;
    private final HtmlRenderer renderer;
    private final MediaUrlResolver mediaUrlResolver;

    public MarkdownRendererService() {
        this(null);
    }

    @Autowired
    public MarkdownRendererService(MediaUrlResolver mediaUrlResolver) {
        MutableDataSet options = new MutableDataSet();
        options.set(Parser.EXTENSIONS, List.of(
                TablesExtension.create(),
                AutolinkExtension.create()
        ));
        this.parser = Parser.builder(options).build();
        this.renderer = HtmlRenderer.builder(options).build();
        this.mediaUrlResolver = mediaUrlResolver;
    }

    public String renderSafeHtml(String markdown) {
        return renderSafeHtml(markdown, null);
    }

    /**
     * Returns every absolute http(s) link target found in the Markdown body (document order, with duplicates).
     */
    public List<String> extractHttpLinks(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return List.of();
        }
        Document doc = Jsoup.parseBodyFragment(renderer.render(parser.parse(markdown)));
        List<String> links = new java.util.ArrayList<>();
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href").trim();
            String lower = href.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("http://") || lower.startsWith("https://")) {
                links.add(href);
            }
        }
        return links;
    }

    public String renderSafeHtml(String markdown, java.util.function.Function<String, LinkRewrite> linkRewriter) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String preparedMarkdown = GALLERY_ATTR_LINE.matcher(markdown).replaceAll("");
        preparedMarkdown = tokenizeVideoDirectives(preparedMarkdown);
        Node document = parser.parse(preparedMarkdown);
        String rawHtml = renderer.render(document);
        String cleaned = Jsoup.clean(rawHtml, "https://azblog.local", READER_SAFELIST,
                new Document.OutputSettings().prettyPrint(false));
        Document doc = Jsoup.parseBodyFragment(cleaned);
        doc.outputSettings().prettyPrint(false);

        doc.select("a[href]").forEach(link -> {
            LinkRewrite rewrite = linkRewriter != null ? linkRewriter.apply(link.attr("href").trim()) : null;
            if (rewrite != null && rewrite.internal()) {
                link.attr("href", rewrite.href());
                link.removeAttr("target");
                link.removeAttr("rel");
                link.addClass("link-internal");
                if (rewrite.title() != null) {
                    link.attr("title", rewrite.title());
                }
                return;
            }
            if (rewrite != null) {
                link.attr("href", rewrite.href());
                if (rewrite.title() != null) {
                    link.attr("title", rewrite.title());
                }
                if (rewrite.cssClass() != null) {
                    link.addClass(rewrite.cssClass());
                }
            }
            link.attr("target", "_blank");
            link.attr("rel", "noopener noreferrer");
        });

        for (Element img : doc.select("img")) {
            String src = img.attr("src").trim();
            if (!src.startsWith("/media/")) {
                img.remove();
                continue;
            }
            if (mediaUrlResolver != null) {
                img.attr("src", mediaUrlResolver.resolve(src));
            }
            img.attr("loading", "lazy");
            img.attr("decoding", "async");
        }

        normalizeExcessiveEmphasis(doc);

        for (Element p : doc.select("p")) {
            if (p.children().isEmpty() && p.text().trim().isEmpty()) {
                p.remove();
            }
        }

        for (Element p : doc.select("p")) {
            Element img = p.selectFirst("img");
            if (img == null || p.select("img").size() != 1) {
                continue;
            }
            String text = p.text().trim();
            boolean isStandaloneImage = text.isEmpty();
            boolean isColonGalleryCaption = text.startsWith(":");
            if (!isStandaloneImage && !isColonGalleryCaption) {
                continue;
            }

            Element mediaNode = null;
            if (p.childrenSize() == 1) {
                Element child = p.child(0);
                if (child == img || ("a".equals(child.tagName()) && child.childrenSize() == 1 && child.selectFirst("img") == img)) {
                    mediaNode = child;
                }
            }
            if (mediaNode == null) {
                continue;
            }

            Element figure = new Element("figure").addClass("reader-figure");
            figure.appendChild(mediaNode.clone());

            String caption = isColonGalleryCaption
                    ? text.substring(1).trim()
                    : img.attr("title").trim();
            if (!caption.isBlank()) {
                Element figImg = figure.selectFirst("img");
                if (figImg != null) {
                    figImg.removeAttr("title");
                }
                figure.appendElement("figcaption").text(caption);
            }
            p.replaceWith(figure);
        }

        expandVideoEmbeds(doc);

        return doc.body().html();
    }

    /**
     * Expands strictly-validated video directives ({@code ::video[youtube](ID)}) and standalone
     * bare YouTube/Vimeo/Dailymotion URL paragraphs into safe, privacy-friendly responsive players.
     * Runs strictly AFTER {@code Jsoup.clean} and image sanitization so arbitrary iframes/images
     * in stored Markdown can never pass through.
     */
    private void expandVideoEmbeds(Document doc) {
        for (Element p : doc.select("p")) {
            VideoEmbed embed = detectStandaloneVideoEmbed(p);
            if (embed == null) {
                continue;
            }
            p.replaceWith(buildVideoFigure(embed));
        }
    }

    private VideoEmbed detectStandaloneVideoEmbed(Element p) {
        if (p.selectFirst("img") != null) {
            return null;
        }
        String text = p.text().trim();
        if (text.isEmpty()) {
            return null;
        }
        if (p.childrenSize() == 0) {
            return parseRenderToken(text)
                    .or(() -> VideoEmbed.parseDirective(text))
                    .or(() -> isBareUrlText(text) ? VideoEmbed.parseUrl(text) : java.util.Optional.empty())
                    .orElse(null);
        }
        if (p.childrenSize() == 1 && "a".equals(p.child(0).tagName())) {
            Element a = p.child(0);
            String linkText = a.text().trim();
            if (linkText.equals(text) && isBareUrlText(linkText)) {
                return VideoEmbed.parseUrl(a.attr("href")).orElse(null);
            }
        }
        return null;
    }

    private boolean isBareUrlText(String text) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        return (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("www.") || lower.startsWith("youtu.be/"))
                && !text.contains(" ");
    }

    private Element buildVideoFigure(VideoEmbed embed) {
        Element figure = new Element("figure")
                .addClass("reader-video")
                .attr("data-video-provider", embed.provider().key());

        if (embed.provider() == VideoEmbed.Provider.YOUTUBE) {
            Element facade = figure.appendElement("div")
                    .addClass("reader-video-frame")
                    .addClass("reader-video-facade")
                    .attr("data-embed-url", embed.embedUrl(true))
                    .attr("data-video-title", "YouTube video");

            facade.appendElement("img")
                    .addClass("reader-video-thumb")
                    .attr("src", embed.thumbnailUrl())
                    .attr("alt", "YouTube video önizləməsi")
                    .attr("loading", "lazy")
                    .attr("decoding", "async");

            Element playBtn = facade.appendElement("button")
                    .attr("type", "button")
                    .addClass("reader-video-play")
                    .attr("aria-label", "YouTube videosunu oynat");
            playBtn.appendElement("span")
                    .addClass("reader-video-play-icon")
                    .attr("aria-hidden", "true")
                    .text("▶");
        } else {
            Element frame = figure.appendElement("div").addClass("reader-video-frame");
            frame.appendElement("iframe")
                    .attr("src", embed.embedUrl(false))
                    .attr("title", embed.provider().displayName() + " video")
                    .attr("loading", "lazy")
                    .attr("referrerpolicy", "strict-origin-when-cross-origin")
                    .attr("allow", "fullscreen; picture-in-picture")
                    .attr("allowfullscreen", "");
        }

        Element caption = figure.appendElement("figcaption").addClass("reader-video-caption");
        caption.appendElement("a")
                .attr("href", embed.watchUrl())
                .attr("target", "_blank")
                .attr("rel", "noopener noreferrer")
                .text(embed.provider().externalLabelAz());

        return figure;
    }

    /**
     * Converts standalone {@code ::video[provider](id)} lines into non-Markdown-link tokens
     * prior to Flexmark parsing so {@code [provider](id)} is never interpreted as a relative hyperlink.
     */
    private String tokenizeVideoDirectives(String markdown) {
        if (markdown == null || !markdown.contains("::video[")) {
            return markdown;
        }
        java.util.regex.Matcher matcher = VIDEO_DIRECTIVE_LINE.matcher(markdown);
        StringBuilder sb = new StringBuilder(markdown.length());
        while (matcher.find()) {
            String providerKey = matcher.group(1);
            String id = matcher.group(2);
            String replacement = VideoEmbed.Provider.fromKey(providerKey)
                    .filter(p -> VideoEmbed.isValidId(p, id))
                    .map(p -> "AZBLOGVIDEOSTART" + p.key() + "Z" + id + "ZAZBLOGVIDEOEND")
                    .orElse(matcher.group(0));
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private java.util.Optional<VideoEmbed> parseRenderToken(String text) {
        java.util.regex.Matcher m = VIDEO_RENDER_TOKEN.matcher(text);
        if (!m.matches()) {
            return java.util.Optional.empty();
        }
        return VideoEmbed.Provider.fromKey(m.group(1))
                .filter(p -> VideoEmbed.isValidId(p, m.group(2)))
                .map(p -> new VideoEmbed(p, m.group(2)));
    }

    private void normalizeExcessiveEmphasis(Document doc) {
        int totalChars = nonWhitespaceLength(doc.body().text());
        if (totalChars < MIN_EMPHASIS_NORMALIZE_CHARS) {
            return;
        }

        int boldChars = 0;
        for (Element el : doc.select("strong, b")) {
            if (hasAncestorTag(el, Set.of("strong", "b")) || hasAncestorTag(el, HEADING_TAGS)) {
                continue;
            }
            boldChars += nonWhitespaceLength(el.text());
        }
        if ((double) boldChars / totalChars >= BOLD_UNWRAP_RATIO) {
            for (Element el : doc.select("strong, b")) {
                if (!hasAncestorTag(el, HEADING_TAGS)) {
                    el.unwrap();
                }
            }
        }

        int italicChars = 0;
        Set<String> italicExemptParents = Set.of("h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "figcaption");
        for (Element el : doc.select("em, i")) {
            if (hasAncestorTag(el, Set.of("em", "i")) || hasAncestorTag(el, italicExemptParents)) {
                continue;
            }
            italicChars += nonWhitespaceLength(el.text());
        }
        if ((double) italicChars / totalChars >= ITALIC_UNWRAP_RATIO) {
            for (Element el : doc.select("em, i")) {
                if (!hasAncestorTag(el, italicExemptParents)) {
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
}

package com.azblog.azblog_backend.post;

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
    private static final Pattern GALLERY_ATTR_LINE = Pattern.compile("(?m)^\\s*\\{#gallery-[^}]+\\}\\s*$");
    private static final Set<String> HEADING_TAGS = Set.of("h1", "h2", "h3", "h4", "h5", "h6");

    private static final Safelist READER_SAFELIST = Safelist.relaxed()
            .addTags("hr", "figure", "figcaption")
            .addAttributes("a", "target", "rel")
            .addAttributes("img", "src", "alt", "title", "loading")
            .preserveRelativeLinks(true);

    private final Parser parser;
    private final HtmlRenderer renderer;

    public MarkdownRendererService() {
        MutableDataSet options = new MutableDataSet();
        options.set(Parser.EXTENSIONS, List.of(
                TablesExtension.create(),
                AutolinkExtension.create()
        ));
        this.parser = Parser.builder(options).build();
        this.renderer = HtmlRenderer.builder(options).build();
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
            img.attr("loading", "lazy");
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

        return doc.body().html();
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

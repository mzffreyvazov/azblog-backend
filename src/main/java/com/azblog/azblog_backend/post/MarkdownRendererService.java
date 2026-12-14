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

/**
 * Renders stored archival Markdown to sanitized HTML for the local reader route.
 */
@Service
public class MarkdownRendererService {

    private static final Safelist READER_SAFELIST = Safelist.relaxed()
            .addTags("hr", "figure", "figcaption")
            .addAttributes("a", "target", "rel")
            .addAttributes("img", "src", "alt", "title", "width", "height", "loading")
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
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        Node document = parser.parse(markdown);
        String rawHtml = renderer.render(document);
        String cleaned = Jsoup.clean(rawHtml, "https://azblog.local", READER_SAFELIST,
                new Document.OutputSettings().prettyPrint(false));
        Document doc = Jsoup.parseBodyFragment(cleaned);
        doc.outputSettings().prettyPrint(false);

        doc.select("a[href]").forEach(link -> {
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

        for (Element p : doc.select("p")) {
            if (p.children().isEmpty() && p.text().trim().isEmpty()) {
                p.remove();
            }
        }

        for (Element p : doc.select("p")) {
            if (!p.text().trim().isEmpty()) {
                continue;
            }
            Element img = p.selectFirst("img");
            if (img == null || p.select("img").size() != 1) {
                continue;
            }
            Element content = (p.childrenSize() == 1 && "a".equals(p.child(0).tagName()))
                    ? p.child(0)
                    : img;
            if (p.childrenSize() == 1 && (content == img || content.childrenSize() == 1)) {
                Element figure = new Element("figure").addClass("reader-figure");
                figure.appendChild(content.clone());
                String caption = img.attr("title").trim();
                if (!caption.isBlank()) {
                    Element figImg = figure.selectFirst("img");
                    if (figImg != null) {
                        figImg.removeAttr("title");
                    }
                    figure.appendElement("figcaption").text(caption);
                }
                p.replaceWith(figure);
            }
        }

        return doc.body().html();
    }
}

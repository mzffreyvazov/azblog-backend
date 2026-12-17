package com.azblog.azblog_backend.text;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.Set;

/**
 * Strips wall-of-bold and wall-of-italic styling artifacts from extracted and rendered article HTML
 * while preserving genuine headings, blockquotes, and figure captions.
 */
public final class HtmlEmphasisNormalizer {

    private static final int MIN_EMPHASIS_NORMALIZE_CHARS = 120;
    private static final double BOLD_UNWRAP_RATIO = 0.70;
    private static final double ITALIC_UNWRAP_RATIO = 0.85;
    private static final Set<String> HEADING_TAGS = Set.of("h1", "h2", "h3", "h4", "h5", "h6");
    private static final Set<String> ITALIC_EXEMPT_PARENTS = Set.of("h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "figcaption");

    private HtmlEmphasisNormalizer() {
    }

    public static void normalizeExcessiveEmphasis(Document doc) {
        if (doc == null || doc.body() == null) {
            return;
        }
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
        for (Element el : doc.select("em, i")) {
            if (hasAncestorTag(el, Set.of("em", "i")) || hasAncestorTag(el, ITALIC_EXEMPT_PARENTS)) {
                continue;
            }
            italicChars += nonWhitespaceLength(el.text());
        }
        if ((double) italicChars / totalChars >= ITALIC_UNWRAP_RATIO) {
            for (Element el : doc.select("em, i")) {
                if (!hasAncestorTag(el, ITALIC_EXEMPT_PARENTS)) {
                    el.unwrap();
                }
            }
        }
    }

    private static boolean hasAncestorTag(Element el, Set<String> tagNames) {
        for (Element parent : el.parents()) {
            if (tagNames.contains(parent.tagName())) {
                return true;
            }
        }
        return false;
    }

    private static int nonWhitespaceLength(String text) {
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

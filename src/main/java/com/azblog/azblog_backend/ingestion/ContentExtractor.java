package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.blog.ExtractionConfig;
import com.vladsch.flexmark.html2md.converter.FlexmarkHtmlConverter;
import net.dankito.readability4j.Article;
import net.dankito.readability4j.Readability4J;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Extracts clean article content using Readability4J + Jsoup and converts archival HTML to Markdown.
 */
@Component
public class ContentExtractor {

    private static final int EXCERPT_MAX_CHARS = 220;
    private static final int MIN_READABILITY_CHARS = 80;
    private static final Pattern YOAST_BOILERPLATE = Pattern.compile(
            "The post .* appeared first on .*", Pattern.CASE_INSENSITIVE);
    private static final Pattern MULTI_NEWLINES = Pattern.compile("\\n{3,}");
    private static final Pattern AZ_DIACRITIC = Pattern.compile("[əğşçöüıƏĞŞÇÖÜİ]");
    private static final List<String> FALLBACK_SELECTORS = List.of(
            "article",
            "div.post div.main",
            "div.entry-content",
            "div.post-content",
            "div.main",
            "main"
    );

    private final FlexmarkHtmlConverter htmlToMdConverter;

    public ContentExtractor() {
        this.htmlToMdConverter = FlexmarkHtmlConverter.builder().build();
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
                articleHtml = custom.html();
            }
        }

        if (articleHtml == null || Jsoup.parseBodyFragment(articleHtml).text().trim().length() < MIN_READABILITY_CHARS) {
            Readability4J readability = new Readability4J(url, doc.outerHtml());
            Article article = readability.parse();
            if (article != null) {
                articleTitle = cleanText(article.getTitle());
                if (article.getContent() != null && !article.getContent().isBlank()) {
                    String candidateText = cleanText(Jsoup.parseBodyFragment(article.getContent()).text());
                    if (candidateText.length() >= MIN_READABILITY_CHARS) {
                        articleHtml = article.getContent();
                    }
                }
            }
        }

        if (articleHtml == null || Jsoup.parseBodyFragment(articleHtml).text().trim().length() < MIN_READABILITY_CHARS) {
            for (String selector : FALLBACK_SELECTORS) {
                Element candidate = doc.selectFirst(selector);
                if (candidate != null) {
                    String candidateText = cleanText(candidate.text());
                    if (candidateText.length() >= MIN_READABILITY_CHARS) {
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
        if (stripImages) {
            cleanFragment.select("img, picture, div.wp-caption, figure").remove();
        }
        String sanitizedArticleHtml = Jsoup.clean(
                cleanFragment.body().html(),
                url,
                Safelist.relaxed().removeTags("img")
        );

        String markdown = cleanMarkdown(htmlToMdConverter.convert(sanitizedArticleHtml));
        String plainText = cleanText(cleanFragment.text());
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
        doc.select("p").forEach(p -> {
            if (YOAST_BOILERPLATE.matcher(cleanText(p.text())).matches()) {
                p.remove();
            }
        });
        String plainText = cleanText(doc.text());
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
        for (Element img : doc.select("img[src]")) {
            String src = img.attr("src").trim();
            if (isUsableImageUrl(src)) {
                return src;
            }
        }
        return null;
    }

    public boolean isUsableImageUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        return !lower.contains("gravatar.com/blavatar")
                && !lower.contains("stats.wordpress.com")
                && !lower.contains("botd.gif")
                && !lower.contains("s.w.org")
                && !lower.contains("favicon");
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
            if (!firstHasAz && secondHasAz && initialsMatch(firstHalf, secondHalf)) {
                return secondHalf;
            }
            if (firstHasAz && !secondHasAz && initialsMatch(firstHalf, secondHalf)) {
                return firstHalf;
            }
        }
        int baiIdx = cleaned.indexOf(" BAİ ");
        if (baiIdx > 0 && cleaned.startsWith("BRI ")) {
            return cleaned.substring(baiIdx + 1).trim();
        }
        return cleaned;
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
            case 'ə' -> 'e';
            case 'ğ' -> 'g';
            case 'ş' -> 's';
            case 'ç' -> 'c';
            case 'ö' -> 'o';
            case 'ü' -> 'u';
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
        doc.select(
                "script, style, noscript, iframe, svg, form, nav, footer, aside, " +
                "#wm-ipp-base, #wm-ipp, #donato, .wpadvert, #jp-post-flair, .sharedaddy, " +
                ".robots-nocontent, #comments, .comments, ol.commentlist, #respond, .post-likes-widget, " +
                ".m-a-box-container, .molongui-authorship-box, .oceanwp-social-share, .entry-share, .related-posts"
        ).remove();
        if (stripImages) {
            doc.select("img, picture").remove();
        }
    }

    private String cleanMarkdown(String markdown) {
        if (markdown == null) {
            return "";
        }
        String normalized = markdown
                .replace('\u00A0', ' ')
                .replace("\r\n", "\n")
                .trim();
        return MULTI_NEWLINES.matcher(normalized).replaceAll("\n\n");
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

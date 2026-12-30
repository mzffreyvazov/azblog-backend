package com.azblog.azblog_backend.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateCspComplianceTest {

    private static final Pattern INLINE_SCRIPT_OPEN = Pattern.compile("<script(?![^>]*\\b(?:src|th:src)=)[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern INLINE_EVENT_ATTR = Pattern.compile("\\bon(?:click|error|load|change|submit|input|keydown|keyup)\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern INLINE_STYLE_ATTR = Pattern.compile("\\s(?:th:)?style\\s*=", Pattern.CASE_INSENSITIVE);

    @Test
    void templatesAndDynamicCardMarkupContainNoInlineScriptsEventHandlersOrStyles() throws IOException {
        Path templatesRoot = Path.of("src/main/resources/templates");
        List<Path> templates;
        try (Stream<Path> walk = Files.walk(templatesRoot)) {
            templates = walk.filter(Files::isRegularFile).toList();
        }
        assertThat(templates).isNotEmpty();

        for (Path template : templates) {
            String html = Files.readString(template);
            assertThat(INLINE_SCRIPT_OPEN.matcher(html).find())
                    .as("Inline <script> in %s", template)
                    .isFalse();
            assertThat(INLINE_EVENT_ATTR.matcher(html).find())
                    .as("Inline event handler attribute in %s", template)
                    .isFalse();
            assertThat(INLINE_STYLE_ATTR.matcher(html).find())
                    .as("Inline style attribute in %s", template)
                    .isFalse();
        }

        for (String jsFile : List.of("bookmarks.js", "site.js", "theme-init.js", "reader.js", "triage.js", "authors.js")) {
            String js = Files.readString(Path.of("src/main/resources/static/js/" + jsFile));
            assertThat(INLINE_EVENT_ATTR.matcher(js).find())
                    .as("Inline event handler generated in %s", jsFile)
                    .isFalse();
            assertThat(INLINE_STYLE_ATTR.matcher(js).find())
                    .as("Inline style generated in %s", jsFile)
                    .isFalse();
        }
    }

    @Test
    void darkModeAndMobileTopicScrollerWiringIsPresentAndCspSafe() throws IOException {
        String layout = Files.readString(Path.of("src/main/resources/templates/fragments/layout.html"));
        int themeInitIdx = layout.indexOf("theme-init.js");
        int cssIdx = layout.indexOf("editorial.css");
        assertThat(themeInitIdx).isGreaterThan(0);
        assertThat(cssIdx).isGreaterThan(themeInitIdx);
        assertThat(layout)
                .contains("viewport-fit=cover")
                .contains("name=\"color-scheme\"")
                .contains("data-theme-color")
                .contains("data-theme-toggle")
                .contains("class=\"skip-link\"");

        String css = Files.readString(Path.of("src/main/resources/static/css/editorial.css"));
        assertThat(css)
                .contains("html[data-theme=\"dark\"]")
                .contains("@media (prefers-color-scheme: dark)")
                .contains("@view-transition")
                .contains("content-visibility: auto")
                .contains("contain-intrinsic-size:")
                .contains("@property --fade-start")
                .contains("animation-timeline: scroll(self inline)")
                .contains(".theme-toggle")
                .contains("scroll-padding-inline");

        String themeInit = Files.readString(Path.of("src/main/resources/static/js/theme-init.js"));
        assertThat(themeInit)
                .contains("azblog_theme_v1")
                .contains("data-theme")
                .contains("meta[name=\"color-scheme\"]");

        String siteJs = Files.readString(Path.of("src/main/resources/static/js/site.js"));
        assertThat(siteJs)
                .contains("azblog_theme_v1")
                .contains("data-theme-toggle")
                .contains(".topic-bar")
                .contains(".topic-pill.is-active")
                .contains("IntersectionObserver");

        String feedHtml = Files.readString(Path.of("src/main/resources/templates/feed/index.html"));
        String authorProfileHtml = Files.readString(Path.of("src/main/resources/templates/authors/profile.html"));
        assertThat(feedHtml).contains("aria-current=").contains("id=\"main-content\"");
        assertThat(authorProfileHtml).contains("aria-current=").contains("id=\"main-content\"");
    }
}

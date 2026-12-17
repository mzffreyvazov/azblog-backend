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

        String bookmarksJs = Files.readString(Path.of("src/main/resources/static/js/bookmarks.js"));
        assertThat(INLINE_EVENT_ATTR.matcher(bookmarksJs).find())
                .as("Inline event handler generated in bookmarks.js")
                .isFalse();
        assertThat(INLINE_STYLE_ATTR.matcher(bookmarksJs).find())
                .as("Inline style generated in bookmarks.js")
                .isFalse();
    }
}

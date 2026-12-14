package com.azblog.azblog_backend.blog;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Generates URL-safe ASCII slugs with proper Azerbaijani character transliteration.
 */
public final class SlugGenerator {

    private static final int MAX_BASE_LENGTH = 90;
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final Pattern EDGE_HYPHENS = Pattern.compile("^-+|-+$");

    private SlugGenerator() {
    }

    public static String toSlug(String input) {
        if (input == null || input.isBlank()) {
            return "post";
        }
        StringBuilder mapped = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            switch (ch) {
                case 'ə', 'Ə' -> mapped.append('e');
                case 'ğ', 'Ğ' -> mapped.append('g');
                case 'ş', 'Ş' -> mapped.append('s');
                case 'ç', 'Ç' -> mapped.append('c');
                case 'ö', 'Ö' -> mapped.append('o');
                case 'ü', 'Ü' -> mapped.append('u');
                case 'ı', 'İ', 'I' -> mapped.append('i');
                default -> mapped.append(ch);
            }
        }
        String normalized = Normalizer.normalize(mapped.toString(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
        String slug = NON_ALNUM.matcher(normalized).replaceAll("-");
        slug = EDGE_HYPHENS.matcher(slug).replaceAll("");
        if (slug.isEmpty()) {
            return "post";
        }
        if (slug.length() > MAX_BASE_LENGTH) {
            slug = slug.substring(0, MAX_BASE_LENGTH);
            slug = EDGE_HYPHENS.matcher(slug).replaceAll("");
        }
        return slug.isEmpty() ? "post" : slug;
    }
}

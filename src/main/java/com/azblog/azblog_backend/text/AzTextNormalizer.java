package com.azblog.azblog_backend.text;

/**
 * Shared Azerbaijani text normalization and whitespace cleanup helpers.
 */
public final class AzTextNormalizer {

    private AzTextNormalizer() {
    }

    /**
     * Normalizes Azerbaijani text to lowercase ASCII, matching PostgreSQL {@code az_normalize(TEXT)}.
     */
    public static String azNormalize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            char mapped = switch (ch) {
                case 'Ə', 'ə' -> 'e';
                case 'Ğ', 'ğ' -> 'g';
                case 'İ', 'ı', 'I' -> 'i';
                case 'Ö', 'ö' -> 'o';
                case 'Ü', 'ü' -> 'u';
                case 'Ş', 'ş' -> 's';
                case 'Ç', 'ç' -> 'c';
                default -> Character.toLowerCase(ch);
            };
            sb.append(mapped);
        }
        return sb.toString();
    }

    /**
     * Converts non-breaking spaces to normal spaces, collapses whitespace runs, and trims.
     */
    public static String cleanWhitespace(String input) {
        if (input == null) {
            return "";
        }
        return input.replace('\u00A0', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }
}

package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.text.AzTextNormalizer;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Normalizes raw Azerbaijani/English author strings, collapses bilingual duplicates,
 * filters generic placeholder usernames, and computes phonetic match keys.
 */
@Component
public class AuthorNameNormalizer {

    private static final Pattern AZ_DIACRITIC = Pattern.compile("[əğşçöüıƏĞŞÇÖÜİ]");
    private static final Set<String> GENERIC_AUTHORS = Set.of(
            "admin", "administrator", "unknown", "anonymous", "author", "user", "blogger", "editor", "briadmin"
    );

    /**
     * Collapses bilingual duplicated author names (e.g. "Shalala Mammadova Şəlalə Məmmədova"
     * or "BRI Economic Team BAİ İqtisadi Qrupu") to the native Azerbaijani version.
     */
    public String normalizeAuthor(String rawAuthor) {
        String cleaned = AzTextNormalizer.cleanWhitespace(rawAuthor);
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

    public boolean isGenericAuthor(String rawAuthor) {
        if (rawAuthor == null || rawAuthor.isBlank()) {
            return true;
        }
        return GENERIC_AUTHORS.contains(rawAuthor.trim().toLowerCase(Locale.ROOT));
    }

    public String authorMatchKey(String input) {
        return foldForAuthorMatch(input);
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
}

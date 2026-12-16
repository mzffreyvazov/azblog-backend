package com.azblog.azblog_backend.web;

import java.util.List;

/**
 * Page-level SEO, OpenGraph, Twitter Card, canonical URL, and robots metadata.
 */
public record PageMeta(
        String title,
        String description,
        String canonicalUrl,
        String ogType,
        String imageUrl,
        String imageAlt,
        String twitterCard,
        String publishedIso,
        String authorName,
        String sectionName,
        List<String> tags,
        boolean noindex
) {

    public static PageMeta noIndex(String title) {
        return new PageMeta(
                title,
                "azblog — müstəqil Azərbaycan bloqları kataloqu və rəqəmsal arxivi.",
                null,
                "website",
                null,
                null,
                "summary",
                null,
                null,
                null,
                List.of(),
                true
        );
    }
}

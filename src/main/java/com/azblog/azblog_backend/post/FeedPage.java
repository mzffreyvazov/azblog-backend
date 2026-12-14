package com.azblog.azblog_backend.post;

import java.util.ArrayList;
import java.util.List;

public record FeedPage(
        List<Post> posts,
        long totalCount,
        int page,
        int pageSize,
        int totalPages,
        List<Integer> pageNumbers
) {

    public boolean hasPrevious() {
        return page > 1;
    }

    public boolean hasNext() {
        return page < totalPages;
    }

    /**
     * Builds a compact list of page numbers with {@code null} representing ellipses.
     */
    public static List<Integer> buildPageNumbers(int currentPage, int totalPages) {
        if (totalPages <= 1) {
            return List.of(1);
        }
        List<Integer> pages = new ArrayList<>();
        if (totalPages <= 7) {
            for (int i = 1; i <= totalPages; i++) {
                pages.add(i);
            }
            return pages;
        }

        int windowStart = Math.max(2, currentPage - 1);
        int windowEnd = Math.min(totalPages - 1, currentPage + 1);
        if (currentPage <= 3) {
            windowEnd = Math.min(totalPages - 1, 4);
        } else if (currentPage >= totalPages - 2) {
            windowStart = Math.max(2, totalPages - 3);
        }

        pages.add(1);
        if (windowStart > 3) {
            pages.add(null);
        } else if (windowStart == 3) {
            pages.add(2);
        }

        for (int i = windowStart; i <= windowEnd; i++) {
            pages.add(i);
        }

        if (windowEnd < totalPages - 2) {
            pages.add(null);
        } else if (windowEnd == totalPages - 2) {
            pages.add(totalPages - 1);
        }
        pages.add(totalPages);
        return pages;
    }
}

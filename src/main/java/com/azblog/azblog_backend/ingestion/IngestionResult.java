package com.azblog.azblog_backend.ingestion;

public record IngestionResult(
        Long blogId,
        String blogName,
        int fetchedCount,
        int savedCount,
        int upgradedCount,
        int skippedDuplicateCount,
        int failedPostCount,
        String errorMessage
) {
    public IngestionResult(Long blogId,
                           String blogName,
                           int fetchedCount,
                           int savedCount,
                           int skippedDuplicateCount,
                           int failedPostCount,
                           String errorMessage) {
        this(blogId, blogName, fetchedCount, savedCount, 0, skippedDuplicateCount, failedPostCount, errorMessage);
    }

    public IngestionResult(Long blogId,
                           String blogName,
                           int fetchedCount,
                           int savedCount,
                           int skippedDuplicateCount,
                           String errorMessage) {
        this(blogId, blogName, fetchedCount, savedCount, 0, skippedDuplicateCount, 0, errorMessage);
    }

    public boolean isSuccess() {
        return errorMessage == null;
    }
}

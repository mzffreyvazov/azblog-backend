package com.azblog.azblog_backend.ingestion;

public record IngestionResult(
        Long blogId,
        String blogName,
        int fetchedCount,
        int savedCount,
        int skippedDuplicateCount,
        String errorMessage
) {
    public boolean isSuccess() {
        return errorMessage == null;
    }
}

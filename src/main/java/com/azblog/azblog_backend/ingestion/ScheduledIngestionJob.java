package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.triage.AdminJobCoordinator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Periodically refreshes {@code ACTIVE} blogs via {@link AdminJobCoordinator} when enabled.
 */
@Component
@ConditionalOnProperty(prefix = "azblog.ingestion", name = "schedule-enabled", havingValue = "true")
public class ScheduledIngestionJob {

    private static final Logger log = LoggerFactory.getLogger(ScheduledIngestionJob.class);

    private final AdminJobCoordinator adminJobCoordinator;
    private final IngestionOrchestrator ingestionOrchestrator;

    public ScheduledIngestionJob(AdminJobCoordinator adminJobCoordinator,
                                 IngestionOrchestrator ingestionOrchestrator) {
        this.adminJobCoordinator = adminJobCoordinator;
        this.ingestionOrchestrator = ingestionOrchestrator;
    }

    @Scheduled(cron = "${azblog.ingestion.schedule-cron:0 0 */6 * * *}")
    public void refreshActiveBlogs() {
        AdminJobCoordinator.SubmissionResult result = adminJobCoordinator.submit(
                "scheduled-ingest-active",
                "Planlı yeniləmə (Aktiv bloqlar)",
                () -> {
                    List<IngestionResult> results = ingestionOrchestrator.ingestActiveBlogs();
                    return results.stream()
                            .map(r -> r.isSuccess()
                                    ? String.format("%s: +%d yeni (oxundu: %d)", r.blogName(), r.savedCount(), r.fetchedCount())
                                    : String.format("%s: XƏTA (%s)", r.blogName(), r.errorMessage()))
                            .collect(Collectors.joining(" · "));
                }
        );
        if (!result.accepted()) {
            log.info("Skipping scheduled active-blog ingestion: previous run is still active");
        }
    }
}

package com.azblog.azblog_backend.triage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Coordinates long-running admin and scheduled background jobs on Java 21 virtual threads
 * with per-key single-run locking and bounded recent status tracking.
 */
@Service
public class AdminJobCoordinator {

    private static final Logger log = LoggerFactory.getLogger(AdminJobCoordinator.class);
    private static final int MAX_HISTORY = 20;

    private final TaskExecutor taskExecutor;
    private final Set<String> runningKeys = ConcurrentHashMap.newKeySet();
    private final Map<String, JobSnapshot> jobs = new ConcurrentHashMap<>();

    public AdminJobCoordinator(@Qualifier("adminJobExecutor") TaskExecutor taskExecutor) {
        this.taskExecutor = taskExecutor;
    }

    public SubmissionResult submit(String jobKey, String label, Supplier<String> task) {
        if (jobKey == null || jobKey.isBlank()) {
            throw new IllegalArgumentException("jobKey must not be blank");
        }
        if (!runningKeys.add(jobKey)) {
            return new SubmissionResult(false, jobs.get(jobKey));
        }

        OffsetDateTime startedAt = OffsetDateTime.now();
        JobSnapshot runningSnapshot = new JobSnapshot(jobKey, label, JobStatus.RUNNING, startedAt, null, null);
        jobs.put(jobKey, runningSnapshot);
        trimHistoryIfNeeded();

        try {
            taskExecutor.execute(() -> {
                try {
                    String summary = task.get();
                    jobs.put(jobKey, new JobSnapshot(
                            jobKey, label, JobStatus.COMPLETED, startedAt, OffsetDateTime.now(), summary));
                } catch (Throwable ex) {
                    log.error("Background admin job '{}' ({}) failed: {}", jobKey, label, ex.getMessage(), ex);
                    String msg = (ex.getMessage() != null && !ex.getMessage().isBlank())
                            ? ex.getMessage()
                            : ex.getClass().getSimpleName();
                    jobs.put(jobKey, new JobSnapshot(
                            jobKey, label, JobStatus.FAILED, startedAt, OffsetDateTime.now(), msg));
                } finally {
                    runningKeys.remove(jobKey);
                    trimHistoryIfNeeded();
                }
            });
        } catch (RuntimeException ex) {
            runningKeys.remove(jobKey);
            jobs.put(jobKey, new JobSnapshot(
                    jobKey, label, JobStatus.FAILED, startedAt, OffsetDateTime.now(), ex.getMessage()));
            throw ex;
        }
        return new SubmissionResult(true, runningSnapshot);
    }

    public List<JobSnapshot> getRecentJobs() {
        return jobs.values().stream()
                .sorted(Comparator
                        .comparing((JobSnapshot j) -> j.status() == JobStatus.RUNNING ? 0 : 1)
                        .thenComparing(JobSnapshot::startedAt, Comparator.reverseOrder()))
                .toList();
    }

    public boolean isRunning(String jobKey) {
        return jobKey != null && runningKeys.contains(jobKey);
    }

    private void trimHistoryIfNeeded() {
        if (jobs.size() <= MAX_HISTORY) {
            return;
        }
        List<JobSnapshot> finishedOldestFirst = jobs.values().stream()
                .filter(j -> j.status() != JobStatus.RUNNING)
                .sorted(Comparator.comparing(JobSnapshot::startedAt))
                .toList();
        int excess = jobs.size() - MAX_HISTORY;
        for (int i = 0; i < excess && i < finishedOldestFirst.size(); i++) {
            JobSnapshot candidate = finishedOldestFirst.get(i);
            jobs.remove(candidate.key(), candidate);
        }
    }

    public enum JobStatus {
        RUNNING,
        COMPLETED,
        FAILED
    }

    public record JobSnapshot(
            String key,
            String label,
            JobStatus status,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            String summary
    ) {
    }

    public record SubmissionResult(boolean accepted, JobSnapshot job) {
    }
}

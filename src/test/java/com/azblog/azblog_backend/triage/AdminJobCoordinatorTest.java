package com.azblog.azblog_backend.triage;

import com.azblog.azblog_backend.ingestion.IngestionOrchestrator;
import com.azblog.azblog_backend.ingestion.ScheduledIngestionJob;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AdminJobCoordinatorTest {

    @Test
    void rejectsDuplicateRunningJobAndAllowsResubmissionAfterCompletionOrFailure() throws Exception {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("test-job-");
        executor.setVirtualThreads(true);
        AdminJobCoordinator coordinator = new AdminJobCoordinator(executor);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        AdminJobCoordinator.SubmissionResult first = coordinator.submit("ingest-all", "Ingest All", () -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to release");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "42 posts saved";
        });

        assertThat(first.accepted()).isTrue();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(coordinator.isRunning("ingest-all")).isTrue();

        AdminJobCoordinator.SubmissionResult duplicate =
                coordinator.submit("ingest-all", "Ingest All", () -> "should not run");
        assertThat(duplicate.accepted()).isFalse();
        assertThat(duplicate.job().status()).isEqualTo(AdminJobCoordinator.JobStatus.RUNNING);

        release.countDown();
        waitUntilIdle(coordinator, "ingest-all");

        AdminJobCoordinator.JobSnapshot completed = coordinator.getRecentJobs().stream()
                .filter(j -> j.key().equals("ingest-all"))
                .findFirst()
                .orElseThrow();
        assertThat(completed.status()).isEqualTo(AdminJobCoordinator.JobStatus.COMPLETED);
        assertThat(completed.summary()).isEqualTo("42 posts saved");
        assertThat(completed.finishedAt()).isNotNull();

        AdminJobCoordinator.SubmissionResult failing = coordinator.submit("fail-job", "Fail Job", () -> {
            throw new IllegalStateException("Upstream timeout");
        });
        assertThat(failing.accepted()).isTrue();
        waitUntilIdle(coordinator, "fail-job");

        AdminJobCoordinator.JobSnapshot failed = coordinator.getRecentJobs().stream()
                .filter(j -> j.key().equals("fail-job"))
                .findFirst()
                .orElseThrow();
        assertThat(failed.status()).isEqualTo(AdminJobCoordinator.JobStatus.FAILED);
        assertThat(failed.summary()).contains("Upstream timeout");

        // Lock must be released after failure so re-submission is accepted
        AdminJobCoordinator.SubmissionResult rerun =
                coordinator.submit("fail-job", "Fail Job", () -> "recovered");
        assertThat(rerun.accepted()).isTrue();
        waitUntilIdle(coordinator, "fail-job");

        AdminJobCoordinator.JobSnapshot recovered = coordinator.getRecentJobs().stream()
                .filter(j -> j.key().equals("fail-job"))
                .findFirst()
                .orElseThrow();
        assertThat(recovered.status()).isEqualTo(AdminJobCoordinator.JobStatus.COMPLETED);
        assertThat(recovered.summary()).isEqualTo("recovered");
    }

    @Test
    void scheduledIngestionJobLoadsOnlyWhenScheduleEnabledIsTrue() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(ScheduledIngestionJob.class)
                .withBean(AdminJobCoordinator.class, () -> mock(AdminJobCoordinator.class))
                .withBean(IngestionOrchestrator.class, () -> mock(IngestionOrchestrator.class));

        runner.withPropertyValues("azblog.ingestion.schedule-enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(ScheduledIngestionJob.class));

        runner.withPropertyValues("azblog.ingestion.schedule-enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(ScheduledIngestionJob.class));
    }

    private void waitUntilIdle(AdminJobCoordinator coordinator, String key) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000L;
        while (coordinator.isRunning(key) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertThat(coordinator.isRunning(key)).isFalse();
    }
}

package com.azblog.azblog_backend.triage;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Configures virtual-thread background execution for admin tasks and scheduled ingestion.
 */
@Configuration
@EnableScheduling
public class AdminJobConfig {

    @Bean(name = "adminJobExecutor")
    public AsyncTaskExecutor adminJobExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("admin-job-");
        executor.setVirtualThreads(true);
        executor.setTaskTerminationTimeout(10_000L);
        return executor;
    }
}

package com.azblog.azblog_backend.ingestion;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "azblog.ingestion")
public class IngestionProperties {

    @Min(1)
    private int maxPostsPerRun = 15;
    @Min(0)
    private long waybackDelayMs = 1500;
    @Min(1)
    private int cdxLimit = 250;
    @Min(1)
    @Max(300)
    private int httpTimeoutSeconds = 60;
    @NotBlank
    private String userAgent = "Mozilla/5.0 (compatible; AzBlogBot/1.0)";
    private boolean scheduleEnabled = false;
    @NotBlank
    private String scheduleCron = "0 0 */6 * * *";

    public int getMaxPostsPerRun() {
        return maxPostsPerRun;
    }

    public void setMaxPostsPerRun(int maxPostsPerRun) {
        this.maxPostsPerRun = maxPostsPerRun;
    }

    public long getWaybackDelayMs() {
        return waybackDelayMs;
    }

    public void setWaybackDelayMs(long waybackDelayMs) {
        this.waybackDelayMs = waybackDelayMs;
    }

    public int getCdxLimit() {
        return cdxLimit;
    }

    public void setCdxLimit(int cdxLimit) {
        this.cdxLimit = cdxLimit;
    }

    public int getHttpTimeoutSeconds() {
        return httpTimeoutSeconds;
    }

    public void setHttpTimeoutSeconds(int httpTimeoutSeconds) {
        this.httpTimeoutSeconds = httpTimeoutSeconds;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public boolean isScheduleEnabled() {
        return scheduleEnabled;
    }

    public void setScheduleEnabled(boolean scheduleEnabled) {
        this.scheduleEnabled = scheduleEnabled;
    }

    public String getScheduleCron() {
        return scheduleCron;
    }

    public void setScheduleCron(String scheduleCron) {
        if (scheduleCron != null && !scheduleCron.isBlank()) {
            this.scheduleCron = scheduleCron.trim();
        }
    }
}

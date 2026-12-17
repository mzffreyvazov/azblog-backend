package com.azblog.azblog_backend.ingestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "azblog.ingestion")
public class IngestionProperties {

    private int maxPostsPerRun = 15;
    private long waybackDelayMs = 1500;
    private int cdxLimit = 250;
    private int httpTimeoutSeconds = 60;
    private String userAgent = "Mozilla/5.0 (compatible; AzBlogBot/1.0)";
    private boolean scheduleEnabled = false;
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

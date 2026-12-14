package com.azblog.azblog_backend.media;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "azblog.media")
public class MediaProperties {

    private String storageDir = "./data/media";
    private long maxFileSizeBytes = 10 * 1024 * 1024L;
    private long waybackMediaDelayMs = 200L;
    private int imageTimeoutSeconds = 15;
    private int waybackConcurrency = 3;
    private int liveConcurrency = 6;

    public String getStorageDir() {
        return storageDir;
    }

    public void setStorageDir(String storageDir) {
        if (storageDir != null && !storageDir.isBlank()) {
            this.storageDir = storageDir.trim();
        }
    }

    public long getMaxFileSizeBytes() {
        return maxFileSizeBytes;
    }

    public void setMaxFileSizeBytes(long maxFileSizeBytes) {
        if (maxFileSizeBytes > 0) {
            this.maxFileSizeBytes = maxFileSizeBytes;
        }
    }

    public long getWaybackMediaDelayMs() {
        return waybackMediaDelayMs;
    }

    public void setWaybackMediaDelayMs(long waybackMediaDelayMs) {
        if (waybackMediaDelayMs >= 0) {
            this.waybackMediaDelayMs = waybackMediaDelayMs;
        }
    }

    public int getImageTimeoutSeconds() {
        return imageTimeoutSeconds;
    }

    public void setImageTimeoutSeconds(int imageTimeoutSeconds) {
        if (imageTimeoutSeconds > 0) {
            this.imageTimeoutSeconds = imageTimeoutSeconds;
        }
    }

    public int getWaybackConcurrency() {
        return waybackConcurrency;
    }

    public void setWaybackConcurrency(int waybackConcurrency) {
        if (waybackConcurrency > 0) {
            this.waybackConcurrency = waybackConcurrency;
        }
    }

    public int getLiveConcurrency() {
        return liveConcurrency;
    }

    public void setLiveConcurrency(int liveConcurrency) {
        if (liveConcurrency > 0) {
            this.liveConcurrency = liveConcurrency;
        }
    }
}

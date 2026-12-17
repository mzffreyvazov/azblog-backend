package com.azblog.azblog_backend.media;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "azblog.media")
public class MediaProperties {

    @NotBlank
    private String storageDir = "./data/media";
    @Min(1024)
    private long maxFileSizeBytes = 10 * 1024 * 1024L;
    @Min(0)
    private long waybackMediaDelayMs = 200L;
    @Min(1)
    @Max(120)
    private int imageTimeoutSeconds = 15;
    @Min(1)
    @Max(12)
    private int waybackConcurrency = 3;
    @Min(1)
    @Max(12)
    private int liveConcurrency = 6;
    @Valid
    @NotNull
    private S3 s3 = new S3();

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

    public S3 getS3() {
        return s3;
    }

    public void setS3(S3 s3) {
        if (s3 != null) {
            this.s3 = s3;
        }
    }

    public static class S3 {
        private String bucket = "";
        @NotBlank
        private String region = "us-east-1";
        private String accessKeyId = "";
        private String secretAccessKey = "";
        private String endpoint = "";
        private String keyPrefix = "media/";

        public boolean isEnabled() {
            return bucket != null && !bucket.isBlank();
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket == null ? "" : bucket.trim();
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            if (region != null && !region.isBlank()) {
                this.region = region.trim();
            }
        }

        public String getAccessKeyId() {
            return accessKeyId;
        }

        public void setAccessKeyId(String accessKeyId) {
            this.accessKeyId = accessKeyId == null ? "" : accessKeyId.trim();
        }

        public String getSecretAccessKey() {
            return secretAccessKey;
        }

        public void setSecretAccessKey(String secretAccessKey) {
            this.secretAccessKey = secretAccessKey == null ? "" : secretAccessKey.trim();
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint == null ? "" : endpoint.trim();
        }

        public String getKeyPrefix() {
            return keyPrefix;
        }

        public void setKeyPrefix(String keyPrefix) {
            this.keyPrefix = keyPrefix == null ? "" : keyPrefix.trim();
        }
    }
}

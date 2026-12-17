package com.azblog.azblog_backend.security;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "azblog.security.rate-limit")
public class RateLimitProperties {

    private boolean enabled = true;
    @Min(1)
    private int loginPerMinute = 5;
    @Min(1)
    private int searchApiPerMinute = 30;
    @Min(1)
    private int publicPerMinute = 150;
    @Min(1)
    private int mediaPerMinute = 300;
    @Min(100)
    private int maxTrackedKeys = 10_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getLoginPerMinute() {
        return loginPerMinute;
    }

    public void setLoginPerMinute(int loginPerMinute) {
        if (loginPerMinute > 0) {
            this.loginPerMinute = loginPerMinute;
        }
    }

    public int getSearchApiPerMinute() {
        return searchApiPerMinute;
    }

    public void setSearchApiPerMinute(int searchApiPerMinute) {
        if (searchApiPerMinute > 0) {
            this.searchApiPerMinute = searchApiPerMinute;
        }
    }

    public int getPublicPerMinute() {
        return publicPerMinute;
    }

    public void setPublicPerMinute(int publicPerMinute) {
        if (publicPerMinute > 0) {
            this.publicPerMinute = publicPerMinute;
        }
    }

    public int getMediaPerMinute() {
        return mediaPerMinute;
    }

    public void setMediaPerMinute(int mediaPerMinute) {
        if (mediaPerMinute > 0) {
            this.mediaPerMinute = mediaPerMinute;
        }
    }

    public int getMaxTrackedKeys() {
        return maxTrackedKeys;
    }

    public void setMaxTrackedKeys(int maxTrackedKeys) {
        if (maxTrackedKeys > 0) {
            this.maxTrackedKeys = maxTrackedKeys;
        }
    }
}

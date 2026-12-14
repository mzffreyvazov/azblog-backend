package com.azblog.azblog_backend.blog;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-blog extraction and URL filtering settings stored as JSONB on {@link Blog}.
 */
public class ExtractionConfig {

    private List<String> excludeUrlPatterns = new ArrayList<>();
    private String contentSelector;
    private String dateSelector;

    public ExtractionConfig() {
    }

    public ExtractionConfig(List<String> excludeUrlPatterns, String contentSelector, String dateSelector) {
        this.excludeUrlPatterns = excludeUrlPatterns != null ? new ArrayList<>(excludeUrlPatterns) : new ArrayList<>();
        this.contentSelector = contentSelector;
        this.dateSelector = dateSelector;
    }

    public List<String> getExcludeUrlPatterns() {
        return excludeUrlPatterns;
    }

    public void setExcludeUrlPatterns(List<String> excludeUrlPatterns) {
        this.excludeUrlPatterns = excludeUrlPatterns != null ? new ArrayList<>(excludeUrlPatterns) : new ArrayList<>();
    }

    public String getContentSelector() {
        return contentSelector;
    }

    public void setContentSelector(String contentSelector) {
        this.contentSelector = contentSelector;
    }

    public String getDateSelector() {
        return dateSelector;
    }

    public void setDateSelector(String dateSelector) {
        this.dateSelector = dateSelector;
    }
}

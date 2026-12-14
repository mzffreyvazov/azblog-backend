package com.azblog.azblog_backend.blog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-blog extraction and URL filtering settings stored as JSONB on {@link Blog}.
 */
public class ExtractionConfig {

    private List<String> excludeUrlPatterns = new ArrayList<>();
    private List<String> includeUrlPatterns = new ArrayList<>();
    private Map<String, Integer> patternLimits = new LinkedHashMap<>();
    private String waybackTo;
    private String contentSelector;
    private String dateSelector;
    private boolean archiveBackfill = false;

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

    public List<String> getIncludeUrlPatterns() {
        return includeUrlPatterns;
    }

    public void setIncludeUrlPatterns(List<String> includeUrlPatterns) {
        this.includeUrlPatterns = includeUrlPatterns != null ? new ArrayList<>(includeUrlPatterns) : new ArrayList<>();
    }

    public Map<String, Integer> getPatternLimits() {
        return patternLimits;
    }

    public void setPatternLimits(Map<String, Integer> patternLimits) {
        this.patternLimits = patternLimits != null ? new LinkedHashMap<>(patternLimits) : new LinkedHashMap<>();
    }

    public String getWaybackTo() {
        return waybackTo;
    }

    public void setWaybackTo(String waybackTo) {
        this.waybackTo = waybackTo;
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

    public boolean isArchiveBackfill() {
        return archiveBackfill;
    }

    public void setArchiveBackfill(boolean archiveBackfill) {
        this.archiveBackfill = archiveBackfill;
    }
}

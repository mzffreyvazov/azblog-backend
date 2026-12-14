package com.azblog.azblog_backend.blog;

import com.azblog.azblog_backend.author.Author;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "blogs")
public class Blog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String slug;

    private String author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "default_author_id")
    private Author defaultAuthor;

    @Column(name = "base_url", nullable = false, unique = true)
    private String baseUrl;

    @Column(name = "feed_url")
    private String feedUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "ingest_method", nullable = false)
    private IngestMethod ingestMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "hosting_mode", nullable = false)
    private HostingMode hostingMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "activity_status", nullable = false)
    private ActivityStatus activityStatus = ActivityStatus.ACTIVE;

    @Column(name = "mirror_before_date", nullable = false)
    private LocalDate mirrorBeforeDate = LocalDate.of(2015, 1, 1);

    @Column(name = "requires_triage", nullable = false)
    private boolean requiresTriage = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extraction_config", columnDefinition = "jsonb")
    private ExtractionConfig extractionConfig;

    @Column(name = "last_crawled_at")
    private OffsetDateTime lastCrawledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public Author getDefaultAuthor() {
        return defaultAuthor;
    }

    public void setDefaultAuthor(Author defaultAuthor) {
        this.defaultAuthor = defaultAuthor;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getFeedUrl() {
        return feedUrl;
    }

    public void setFeedUrl(String feedUrl) {
        this.feedUrl = feedUrl;
    }

    public IngestMethod getIngestMethod() {
        return ingestMethod;
    }

    public void setIngestMethod(IngestMethod ingestMethod) {
        this.ingestMethod = ingestMethod;
    }

    public HostingMode getHostingMode() {
        return hostingMode;
    }

    public void setHostingMode(HostingMode hostingMode) {
        this.hostingMode = hostingMode;
    }

    public ActivityStatus getActivityStatus() {
        return activityStatus;
    }

    public void setActivityStatus(ActivityStatus activityStatus) {
        this.activityStatus = activityStatus;
    }

    public LocalDate getMirrorBeforeDate() {
        return mirrorBeforeDate;
    }

    public void setMirrorBeforeDate(LocalDate mirrorBeforeDate) {
        this.mirrorBeforeDate = mirrorBeforeDate;
    }

    public boolean shouldMirrorLocally(OffsetDateTime publishedAt) {
        if (hostingMode == HostingMode.ARCHIVED_MIRROR) {
            return true;
        }
        return publishedAt != null
                && mirrorBeforeDate != null
                && publishedAt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate().isBefore(mirrorBeforeDate);
    }

    public boolean isRequiresTriage() {
        return requiresTriage;
    }

    public void setRequiresTriage(boolean requiresTriage) {
        this.requiresTriage = requiresTriage;
    }

    public ExtractionConfig getExtractionConfig() {
        return extractionConfig;
    }

    public void setExtractionConfig(ExtractionConfig extractionConfig) {
        this.extractionConfig = extractionConfig;
    }

    public OffsetDateTime getLastCrawledAt() {
        return lastCrawledAt;
    }

    public void setLastCrawledAt(OffsetDateTime lastCrawledAt) {
        this.lastCrawledAt = lastCrawledAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}

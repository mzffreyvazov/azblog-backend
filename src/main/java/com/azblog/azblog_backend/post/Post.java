package com.azblog.azblog_backend.post;

import com.azblog.azblog_backend.author.Author;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.topic.Topic;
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
import jakarta.persistence.Transient;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Entity
@Table(name = "posts")
public class Post {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "blog_id", nullable = false)
    private Blog blog;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(name = "canonical_url", nullable = false, unique = true)
    private String canonicalUrl;

    @Column(name = "wayback_url")
    private String waybackUrl;

    private String author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id")
    private Author authorEntity;

    @Column(name = "cover_image_url")
    private String coverImageUrl;

    @Column(name = "published_at")
    private OffsetDateTime publishedAt;

    private String excerpt;

    @Column(name = "raw_text")
    private String rawText;

    @Column(name = "curator_note")
    private String curatorNote;

    @Column(name = "word_count")
    private Integer wordCount;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "tags", columnDefinition = "text[]")
    private String[] tags;

    @Enumerated(EnumType.STRING)
    @Column(name = "curation_status", nullable = false)
    private CurationStatus curationStatus = CurationStatus.PENDING;

    @Column(name = "flagged_for_review", nullable = false)
    private boolean flaggedForReview = false;

    @Column(name = "review_reason")
    private String reviewReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    /** When the post was approved for public display; drives feed freshness. */
    @Column(name = "curated_at")
    private OffsetDateTime curatedAt;

    @Transient
    private HostingMode effectiveHostingMode;

    @Transient
    private List<Topic> canonicalTopics = List.of();

    public Long getId() {
        return id;
    }

    public Blog getBlog() {
        return blog;
    }

    public void setBlog(Blog blog) {
        this.blog = blog;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getCanonicalUrl() {
        return canonicalUrl;
    }

    public void setCanonicalUrl(String canonicalUrl) {
        this.canonicalUrl = canonicalUrl;
    }

    public String getWaybackUrl() {
        return waybackUrl;
    }

    public void setWaybackUrl(String waybackUrl) {
        this.waybackUrl = waybackUrl;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public Author getAuthorEntity() {
        return authorEntity;
    }

    public void setAuthorEntity(Author authorEntity) {
        this.authorEntity = authorEntity;
    }

    public String getCoverImageUrl() {
        return coverImageUrl;
    }

    public void setCoverImageUrl(String coverImageUrl) {
        this.coverImageUrl = coverImageUrl;
    }

    public OffsetDateTime getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(OffsetDateTime publishedAt) {
        this.publishedAt = publishedAt;
    }

    public String getExcerpt() {
        return excerpt;
    }

    public void setExcerpt(String excerpt) {
        this.excerpt = excerpt;
    }

    public String getRawText() {
        return rawText;
    }

    public void setRawText(String rawText) {
        this.rawText = rawText;
    }

    public String getCuratorNote() {
        return curatorNote;
    }

    public void setCuratorNote(String curatorNote) {
        this.curatorNote = curatorNote;
    }

    public Integer getWordCount() {
        return wordCount;
    }

    public void setWordCount(Integer wordCount) {
        this.wordCount = wordCount;
    }

    public String[] getTags() {
        return tags;
    }

    public void setTags(String[] tags) {
        this.tags = tags;
    }

    public List<String> getTagList() {
        return tags == null ? Collections.emptyList() : Arrays.asList(tags);
    }

    public CurationStatus getCurationStatus() {
        return curationStatus;
    }

    public void setCurationStatus(CurationStatus curationStatus) {
        this.curationStatus = curationStatus;
        boolean isPublic = curationStatus == CurationStatus.PUBLISHED || curationStatus == CurationStatus.FEATURED;
        if (isPublic && curatedAt == null) {
            curatedAt = OffsetDateTime.now();
        } else if (!isPublic) {
            curatedAt = null;
        }
    }

    public OffsetDateTime getCuratedAt() {
        return curatedAt;
    }

    public boolean isFlaggedForReview() {
        return flaggedForReview;
    }

    public void setFlaggedForReview(boolean flaggedForReview) {
        this.flaggedForReview = flaggedForReview;
    }

    public String getReviewReason() {
        return reviewReason;
    }

    public void setReviewReason(String reviewReason) {
        this.reviewReason = reviewReason;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public HostingMode getEffectiveHostingMode() {
        if (effectiveHostingMode != null) {
            return effectiveHostingMode;
        }
        return blog != null && blog.getHostingMode() != null
                ? blog.getHostingMode()
                : HostingMode.EXTERNAL_LINK;
    }

    public void setEffectiveHostingMode(HostingMode effectiveHostingMode) {
        this.effectiveHostingMode = effectiveHostingMode;
    }

    public List<Topic> getCanonicalTopics() {
        return canonicalTopics == null ? List.of() : canonicalTopics;
    }

    public void setCanonicalTopics(List<Topic> canonicalTopics) {
        this.canonicalTopics = canonicalTopics == null ? List.of() : canonicalTopics;
    }

    public boolean hasCanonicalTopic(String slug) {
        if (slug == null || canonicalTopics == null) {
            return false;
        }
        for (Topic topic : canonicalTopics) {
            if (slug.equals(topic.getSlug())) {
                return true;
            }
        }
        return false;
    }

    public OffsetDateTime getEffectivePublishedAt() {
        return publishedAt != null ? publishedAt : createdAt;
    }

    public String getDisplayAuthor() {
        if (authorEntity != null && authorEntity.getDisplayName() != null && !authorEntity.getDisplayName().isBlank()) {
            return authorEntity.getDisplayName();
        }
        if (author != null && !author.isBlank()) {
            return author;
        }
        if (blog != null && blog.getAuthor() != null && !blog.getAuthor().isBlank()) {
            return blog.getAuthor();
        }
        return blog != null ? blog.getName() : "";
    }

    public String getAuthorSlug() {
        return authorEntity != null ? authorEntity.getSlug() : null;
    }

    /**
     * True when the post author is non-empty and differs from the parent blog's name.
     */
    public boolean hasDistinctAuthor() {
        String display = getDisplayAuthor();
        if (display == null || display.isBlank()) {
            return false;
        }
        if (blog == null || blog.getName() == null) {
            return true;
        }
        return !display.trim().equalsIgnoreCase(blog.getName().trim());
    }
}

package com.azblog.azblog_backend.author;

import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "authors")
public class Author {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(nullable = false, unique = true)
    private String slug;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "aliases", columnDefinition = "text[]", nullable = false)
    private String[] aliases = new String[0];

    private String bio;

    @Column(name = "avatar_url")
    private String avatarUrl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "external_links", columnDefinition = "jsonb", nullable = false)
    private Map<String, String> externalLinks = new LinkedHashMap<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "private_contact_info", columnDefinition = "jsonb", nullable = false)
    private Map<String, String> privateContactInfo = new LinkedHashMap<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "outreach_status", nullable = false)
    private OutreachStatus outreachStatus = OutreachStatus.NOT_CONTACTED;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    public Long getId() {
        return id;
    }

    void setId(Long id) {
        this.id = id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String[] getAliases() {
        return aliases;
    }

    public void setAliases(String[] aliases) {
        this.aliases = aliases == null ? new String[0] : aliases;
    }

    public List<String> getAliasList() {
        return aliases == null ? Collections.emptyList() : Arrays.asList(aliases);
    }

    public String getBio() {
        return bio;
    }

    public void setBio(String bio) {
        this.bio = bio;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public Map<String, String> getExternalLinks() {
        return externalLinks;
    }

    public void setExternalLinks(Map<String, String> externalLinks) {
        this.externalLinks = externalLinks == null ? new LinkedHashMap<>() : new LinkedHashMap<>(externalLinks);
    }

    public Map<String, String> getPublicExternalLinks() {
        if (externalLinks == null || externalLinks.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> safe = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : externalLinks.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank()
                    && UrlNormalizer.isHttpUrl(entry.getValue())) {
                safe.put(entry.getKey().trim(), entry.getValue().trim());
            }
        }
        return Collections.unmodifiableMap(safe);
    }

    public Map<String, String> getPrivateContactInfo() {
        return privateContactInfo;
    }

    public void setPrivateContactInfo(Map<String, String> privateContactInfo) {
        this.privateContactInfo = privateContactInfo == null ? new LinkedHashMap<>() : new LinkedHashMap<>(privateContactInfo);
    }

    public OutreachStatus getOutreachStatus() {
        return outreachStatus;
    }

    public void setOutreachStatus(OutreachStatus outreachStatus) {
        this.outreachStatus = outreachStatus == null ? OutreachStatus.NOT_CONTACTED : outreachStatus;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}

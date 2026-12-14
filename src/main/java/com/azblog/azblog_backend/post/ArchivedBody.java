package com.azblog.azblog_backend.post;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "archived_bodies")
public class ArchivedBody {

    @Id
    @Column(name = "post_id")
    private Long postId;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId
    @JoinColumn(name = "post_id")
    private Post post;

    @Column(name = "body_markdown", nullable = false)
    private String bodyMarkdown;

    @Column(name = "wayback_timestamp")
    private String waybackTimestamp;

    public Long getPostId() {
        return postId;
    }

    public Post getPost() {
        return post;
    }

    public void setPost(Post post) {
        this.post = post;
    }

    public String getBodyMarkdown() {
        return bodyMarkdown;
    }

    public void setBodyMarkdown(String bodyMarkdown) {
        this.bodyMarkdown = bodyMarkdown;
    }

    public String getWaybackTimestamp() {
        return waybackTimestamp;
    }

    public void setWaybackTimestamp(String waybackTimestamp) {
        this.waybackTimestamp = waybackTimestamp;
    }
}

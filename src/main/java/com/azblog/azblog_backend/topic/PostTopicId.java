package com.azblog.azblog_backend.topic;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class PostTopicId implements Serializable {

    @Column(name = "post_id")
    private Long postId;

    @Column(name = "topic_id")
    private Long topicId;

    public PostTopicId() {
    }

    public PostTopicId(Long postId, Long topicId) {
        this.postId = postId;
        this.topicId = topicId;
    }

    public Long getPostId() {
        return postId;
    }

    public void setPostId(Long postId) {
        this.postId = postId;
    }

    public Long getTopicId() {
        return topicId;
    }

    public void setTopicId(Long topicId) {
        this.topicId = topicId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PostTopicId that)) {
            return false;
        }
        return Objects.equals(postId, that.postId) && Objects.equals(topicId, that.topicId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(postId, topicId);
    }
}

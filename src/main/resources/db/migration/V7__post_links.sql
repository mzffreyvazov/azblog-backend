-- Outbound links found in mirrored post bodies, resolved to internal posts/blogs or rescued via Wayback.
-- archived_bodies.body_markdown stays untouched; rewrites are applied at render time.
CREATE TABLE post_links (
    id              BIGSERIAL PRIMARY KEY,
    source_post_id  BIGINT NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    original_url    TEXT NOT NULL,           -- wayback prefix already unwrapped
    normalized_url  TEXT NOT NULL,           -- UrlNormalizer.dedupKey(original_url)
    target_post_id  BIGINT REFERENCES posts(id) ON DELETE SET NULL,
    target_blog_id  BIGINT REFERENCES blogs(id) ON DELETE SET NULL,
    link_status     TEXT NOT NULL DEFAULT 'UNCHECKED',
    http_status     INT,
    wayback_url     TEXT,
    checked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_post_links_source_url UNIQUE (source_post_id, normalized_url),
    CONSTRAINT chk_post_links_status CHECK (link_status IN
        ('INTERNAL', 'LIVE', 'WAYBACK_RESCUED', 'DEAD_UNARCHIVED', 'UNCHECKED'))
);

CREATE INDEX idx_post_links_target_post ON post_links (target_post_id) WHERE target_post_id IS NOT NULL;
CREATE INDEX idx_post_links_normalized ON post_links (normalized_url);

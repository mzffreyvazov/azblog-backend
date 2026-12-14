CREATE TABLE media_assets (
    id            BIGSERIAL PRIMARY KEY,
    post_id       BIGINT NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    original_url  TEXT NOT NULL,
    wayback_url   TEXT,
    storage_key   TEXT,
    content_type  TEXT,
    sha256        TEXT,
    is_cover      BOOLEAN NOT NULL DEFAULT FALSE,
    status        TEXT NOT NULL DEFAULT 'PENDING',
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_media_assets_post_original UNIQUE (post_id, original_url)
);

CREATE INDEX idx_media_assets_post_id ON media_assets (post_id);
CREATE INDEX idx_media_assets_sha256 ON media_assets (sha256);
CREATE INDEX idx_media_assets_original_status ON media_assets (original_url, status);

ALTER TABLE blogs
    ADD COLUMN activity_status TEXT NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN mirror_before_date DATE NOT NULL DEFAULT DATE '2015-01-01';

UPDATE blogs
SET activity_status = 'ARCHIVED_ONLY'
WHERE hosting_mode = 'ARCHIVED_MIRROR';

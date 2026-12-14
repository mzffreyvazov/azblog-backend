-- curated_at: when the curator/auto-triage approved the post for public display.
-- Feed freshness is measured against this instead of published_at, so unearthed archive
-- essays get the same initial boost as brand-new articles.
ALTER TABLE posts ADD COLUMN curated_at TIMESTAMPTZ;

UPDATE posts
SET curated_at = created_at
WHERE curation_status IN ('PUBLISHED', 'FEATURED') AND curated_at IS NULL;

CREATE INDEX idx_posts_public_curated ON posts (curated_at DESC)
    WHERE curation_status IN ('PUBLISHED', 'FEATURED');

-- Trigram GIN index on normalized author display names and partial index for pending external link checks.
CREATE INDEX IF NOT EXISTS idx_authors_display_name_trgm
    ON authors USING GIN (az_normalize(display_name) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_post_links_external_pending
    ON post_links (normalized_url, checked_at)
    WHERE target_post_id IS NULL AND target_blog_id IS NULL;

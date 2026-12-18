-- Materialize weighted full-text search document as a STORED generated column
-- so search ranking (ts_rank_cd) never de-TOASTs or re-tokenizes posts.raw_text.
ALTER TABLE posts
    ADD COLUMN IF NOT EXISTS search_vector tsvector
    GENERATED ALWAYS AS (
        setweight(to_tsvector('simple', az_normalize(title)), 'A')
        || setweight(to_tsvector('simple', az_normalize(COALESCE(excerpt, ''))), 'B')
        || setweight(to_tsvector('simple', az_normalize(left(COALESCE(raw_text, ''), 100000))), 'C')
    ) STORED;

CREATE INDEX IF NOT EXISTS idx_posts_search_vector
    ON posts USING GIN (search_vector);

DROP INDEX IF EXISTS idx_posts_fts;

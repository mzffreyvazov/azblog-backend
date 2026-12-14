ALTER TABLE blogs
    ADD COLUMN requires_triage BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE blogs
SET requires_triage = TRUE
WHERE slug = 'eli-novruzov';

UPDATE blogs
SET requires_triage = FALSE
WHERE slug = 'baku-research-institute';

ALTER TABLE posts
    ADD COLUMN noteworthy BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN noteworthy_reason TEXT;

CREATE INDEX idx_posts_triage_noteworthy
    ON posts (curation_status, noteworthy DESC, published_at DESC NULLS LAST);

-- Auto-publish existing PENDING posts from sources that do not require editorial triage
UPDATE posts p
SET curation_status = 'PUBLISHED'
FROM blogs b
WHERE p.blog_id = b.id
  AND b.requires_triage = FALSE
  AND p.curation_status = 'PENDING';

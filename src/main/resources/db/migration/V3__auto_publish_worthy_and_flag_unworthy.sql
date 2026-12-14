DROP INDEX IF EXISTS idx_posts_triage_noteworthy;

-- Auto-publish existing PENDING posts from filtered sources that already passed quality check
UPDATE posts p
SET curation_status = 'PUBLISHED'
FROM blogs b
WHERE p.blog_id = b.id
  AND b.requires_triage = TRUE
  AND p.curation_status = 'PENDING'
  AND p.noteworthy = TRUE;

-- Rename columns to clearly represent posts flagged as potentially NOT worthy to publish
ALTER TABLE posts
    RENAME COLUMN noteworthy TO flagged_for_review;

ALTER TABLE posts
    RENAME COLUMN noteworthy_reason TO review_reason;

-- Invert the boolean for filtered sources so flagged_for_review = TRUE marks held/unworthy posts
UPDATE posts p
SET flagged_for_review = NOT p.flagged_for_review,
    review_reason = CASE
        WHEN p.flagged_for_review = TRUE THEN NULL
        WHEN COALESCE(p.word_count, 0) < 150 THEN 'Qısa yazı (' || COALESCE(p.word_count, 0) || ' söz)'
        ELSE 'Redaksiya yoxlaması tələb olunur (' || COALESCE(p.word_count, 0) || ' söz)'
    END
FROM blogs b
WHERE p.blog_id = b.id
  AND b.requires_triage = TRUE;

CREATE INDEX idx_posts_triage_review
    ON posts (curation_status, flagged_for_review DESC, published_at DESC NULLS LAST);

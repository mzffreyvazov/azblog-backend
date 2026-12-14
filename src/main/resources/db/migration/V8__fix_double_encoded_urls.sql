-- Repair posts.canonical_url values that were double/triple percent-encoded (%25C9%2599 -> %C9%99)
-- by the old UrlNormalizer 7-arg URI constructor, and clear stale post_links rows so they re-resolve cleanly.
UPDATE posts
SET canonical_url = regexp_replace(
        regexp_replace(canonical_url, '%25([0-9A-Fa-f]{2})', '%\1', 'g'),
        '%25([0-9A-Fa-f]{2})', '%\1', 'g')
WHERE canonical_url LIKE E'%\\%25%'
  AND NOT EXISTS (
      SELECT 1 FROM posts p2
      WHERE p2.id <> posts.id
        AND p2.canonical_url = regexp_replace(
                regexp_replace(posts.canonical_url, '%25([0-9A-Fa-f]{2})', '%\1', 'g'),
                '%25([0-9A-Fa-f]{2})', '%\1', 'g')
  );

DELETE FROM post_links WHERE normalized_url LIKE E'%\\%25%';

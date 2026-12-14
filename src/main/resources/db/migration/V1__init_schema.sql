CREATE TABLE blogs (
    id                BIGSERIAL PRIMARY KEY,
    name              TEXT NOT NULL,
    slug              TEXT UNIQUE NOT NULL,
    author            TEXT,
    base_url          TEXT UNIQUE NOT NULL,
    feed_url          TEXT,
    ingest_method     TEXT NOT NULL,
    hosting_mode      TEXT NOT NULL,
    extraction_config JSONB,
    last_crawled_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE posts (
    id               BIGSERIAL PRIMARY KEY,
    blog_id          BIGINT NOT NULL REFERENCES blogs(id) ON DELETE CASCADE,
    title            TEXT NOT NULL,
    slug             TEXT UNIQUE NOT NULL,
    canonical_url    TEXT UNIQUE NOT NULL,
    wayback_url      TEXT,
    author           TEXT,
    cover_image_url  TEXT,
    published_at     TIMESTAMPTZ,
    excerpt          TEXT,
    raw_text         TEXT,
    curator_note     TEXT,
    word_count       INT,
    tags             TEXT[],
    curation_status  TEXT NOT NULL DEFAULT 'PENDING',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_posts_status_published ON posts (curation_status, published_at DESC NULLS LAST, created_at DESC);
CREATE INDEX idx_posts_blog_id ON posts (blog_id);

CREATE TABLE archived_bodies (
    post_id           BIGINT PRIMARY KEY REFERENCES posts(id) ON DELETE CASCADE,
    body_markdown     TEXT NOT NULL,
    wayback_timestamp TEXT
);

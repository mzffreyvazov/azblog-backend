CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE OR REPLACE FUNCTION az_normalize(input TEXT)
RETURNS TEXT
LANGUAGE SQL
IMMUTABLE
PARALLEL SAFE
AS $$
    SELECT lower(
        translate(
            COALESCE(input, ''),
            'ƏəĞğİıÖöÜüŞşÇç',
            'EeGgIiOoUuSsCc'
        )
    );
$$;

CREATE TABLE topics (
    id            BIGSERIAL PRIMARY KEY,
    slug          TEXT UNIQUE NOT NULL,
    name_az       TEXT UNIQUE NOT NULL,
    description   TEXT,
    display_order INT NOT NULL DEFAULT 0
);

CREATE TABLE post_topics (
    post_id    BIGINT NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    topic_id   BIGINT NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    source     TEXT NOT NULL DEFAULT 'RULE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (post_id, topic_id),
    CONSTRAINT chk_post_topics_source CHECK (source IN ('RULE', 'MANUAL', 'LLM'))
);

CREATE INDEX idx_post_topics_topic_id ON post_topics (topic_id);

INSERT INTO topics (slug, name_az, description, display_order) VALUES
    ('siyaset', 'Siyasət', 'Daxili və xarici siyasət, dövlət idarəçiliyi, seçkilər və ictimai-siyasi proseslər', 10),
    ('cemiyyet', 'Cəmiyyət', 'İctimai həyat, sosial məsələlər, insan hüquqları, din və gündəlik yaşam', 20),
    ('iqtisadiyyat', 'İqtisadiyyat', 'İqtisadi təhlillər, büdcə, bazarlar, əmək və sosial-iqtisadi göstəricilər', 30),
    ('tarix', 'Tarix', 'Tarixi araşdırmalar, yaddaş, arxiv materialları və yaxın keçmiş', 40),
    ('edebiyyat', 'Ədəbiyyat', 'Ədəbi tənqid, şeir, nəsr, kitab icmalları və ədəbi tərcümələr', 50),
    ('medeniyyet', 'Mədəniyyət', 'Mədəni irs, dil, incəsənət, teatr və ictimai-mədəni proseslər', 60),
    ('kino-musiqi', 'Kino & Musiqi', 'Film tənqidi, musiqi tarixi, muğam və müasir səhnə sənətləri', 70),
    ('felsefe', 'Fəlsəfə', 'Fəlsəfi düşüncə, etika, epistemologiya, ideyalar tarixi və nəzəriyyə', 80),
    ('tehsil', 'Təhsil', 'Elm, universitetlər, pedaqogika və təhsil siyasəti', 90),
    ('media', 'Media', 'Mətbuat, jurnalistika, bloqosfera, podkastlar və rəqəmsal media', 100),
    ('texnologiya', 'Texnologiya', 'İnternet, proqramlaşdırma, sosial şəbəkələr və texnoloji yeniliklər', 110),
    ('fotoqrafiya', 'Fotoqrafiya', 'Foto-esseler, vizual sənədçilik və fotoqrafiya qeydləri', 120),
    ('ferdi-esse', 'Fərdi esse', 'Müəllifin şəxsi müşahidələri, gündəlik qeydləri və sərbəst esselər', 130)
ON CONFLICT (slug) DO NOTHING;

CREATE TABLE authors (
    id                   BIGSERIAL PRIMARY KEY,
    display_name         TEXT NOT NULL,
    slug                 TEXT UNIQUE NOT NULL,
    aliases              TEXT[] NOT NULL DEFAULT '{}',
    bio                  TEXT,
    avatar_url           TEXT,
    external_links       JSONB NOT NULL DEFAULT '{}'::jsonb,
    private_contact_info JSONB NOT NULL DEFAULT '{}'::jsonb,
    outreach_status      TEXT NOT NULL DEFAULT 'NOT_CONTACTED',
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_authors_outreach_status CHECK (
        outreach_status IN ('NOT_CONTACTED', 'CONTACTED', 'APPROVED', 'OPT_OUT')
    )
);

CREATE INDEX idx_authors_display_name_norm ON authors (az_normalize(display_name));

ALTER TABLE blogs
    ADD COLUMN default_author_id BIGINT REFERENCES authors(id) ON DELETE SET NULL;

ALTER TABLE posts
    ADD COLUMN author_id BIGINT REFERENCES authors(id) ON DELETE SET NULL;

CREATE INDEX idx_blogs_default_author_id ON blogs (default_author_id);
CREATE INDEX idx_posts_author_id ON posts (author_id);

CREATE INDEX idx_posts_title_trgm ON posts USING GIN (az_normalize(title) gin_trgm_ops);
CREATE INDEX idx_posts_fts ON posts USING GIN ((
    setweight(to_tsvector('simple', az_normalize(title)), 'A')
    || setweight(to_tsvector('simple', az_normalize(COALESCE(excerpt, ''))), 'B')
    || setweight(to_tsvector('simple', az_normalize(left(COALESCE(raw_text, ''), 100000))), 'C')
));

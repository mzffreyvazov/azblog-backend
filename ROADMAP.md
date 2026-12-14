# `azblog` Implementation Roadmap (Ordered Build Plan)

> **Purpose:** Self-contained handoff document listing what is already built and the exact order of upcoming sprints to reach a public MVP launch (15+ curated Azerbaijani blogs) and Phase 2 features.
>
> **Companion docs:**
> - [PRD.md](./PRD.md) — full product vision & core architecture
> - [SOURCES_BACKLOG.md](./SOURCES_BACKLOG.md) — 75 tracked Azerbaijani blog sources (3 fetched, 72 in backlog)
> - [FEATURE_IDEAS.md](./FEATURE_IDEAS.md) — deeper design notes behind each feature

---

## Current State (Completed — Phase 1 Vertical Slice)

- **Stack:** Java 21, Spring Boot 4.2.0, PostgreSQL 17 (`pgvector/pgvector:pg17` via `compose.yaml`), Flyway (`V1`–`V3`), Thymeleaf + custom editorial CSS (`editorial.css`), default port `8888` (`SERVER_PORT`).
- **Packages (`com.azblog.azblog_backend`):** `blog`, `post`, `ingestion`, `triage`, `web`.
- **Working Ingestion Strategies:**
  - `RssIngestionStrategy` (ROME + Readability4J + `og:image`)
  - `WordPressApiIngestionStrategy` (`/wp-json/wp/v2/posts?_embed=1` + Yoast author/media + `exclude_url_patterns`)
  - `WaybackCdxIngestionStrategy` (CDX `collapse=urlkey`, `wayback_to`, `include_url_patterns`, `pattern_limits`, Readability4J + Flexmark Markdown, per-article author extraction)
- **Working Editorial Policies:**
  - Per-source `requires_triage` (`false` = auto-publish all; `true` = auto-publish posts passing `NoteworthyEvaluator`, hold short/wire-clipping posts as `PENDING` in `/admin/triage` with `review_reason`).
  - Bilingual author deduplication (`ContentExtractor.normalizeAuthor`).
- **Currently Onboarded Data (3 sites):**
  1. **Baku Research Institute** (`WORDPRESS_API`, `EXTERNAL_LINK`) — 100 latest Azerbaijani posts live.
  2. **Əli Novruzov** (`WAYBACK_CDX`, `ARCHIVED_MIRROR`) — 74 essays live + 81 flagged posts in `/admin/triage`.
  3. **Rasional** (`WAYBACK_CDX`, `ARCHIVED_MIRROR`) — 25 essays live + 3 `/videos/` samples in `/admin/triage`.

---

## Ordered Build Plan

### Sprint 1 — Image Preservation, Live Blog Strategies & Pre-2015 Hybrid Hosting
*Goal: Make sure images and all major blog platforms (Blogger, WordPress.com, combined live+Wayback) work cleanly BEFORE onboarding the next ~12 sites.*

1. **Image Recovery & Preservation (`media_assets`):**
   - Flyway migration (`V4`) creating `media_assets` (`id`, `post_id`, `original_url`, `wayback_url`, `storage_key`, `content_type`, `sha256`, `is_cover`, `status`, `created_at`).
   - Stop stripping meaningful content `<img>` tags on archived blogs; resolve Wayback image URLs via `https://web.archive.org/web/{timestamp}im_/{src}` (still skipping tracking pixels, favicons, and `gravatar.com/blavatar`).
   - Download & cache images into a configurable local media directory (or S3/Cloudflare R2 adapter) and serve them via `/media/{sha256}.{ext}` so neither live nor archived posts break over time.
   - Update `MarkdownRendererService` safelist to allow safe `/media/...` `<img>` tags with responsive editorial styling (`figure`/`figcaption`).
   - Backfill images for the 3 already-ingested sites (`Baku Research Institute`, `Əli Novruzov`, `Rasional`) and verify cover & in-post images render cleanly on `/` and `/posts/{id}`.
2. **Additional Ingestion Strategies for Backlog Blogs:**
   - `BloggerAtomIngestionStrategy` (`BLOGGER_ATOM`): paginated Blogger feed (`/feeds/posts/default?alt=json&max-results=150&start-index=1`) covering ~23 Blogspot sites in `SOURCES_BACKLOG.md`.
   - `WordPressComApiIngestionStrategy` (`WORDPRESS_COM_API`): `https://public-api.wordpress.com/rest/v1.1/sites/{host}/posts/?number=100` covering ~20 `*.wordpress.com` sites.
   - Combined **Live + Wayback Backfill** mode (e.g., `archive_backfill: true` in `sources.yaml`) so live blogs missing older posts (such as `ilkinhajiyev.blogspot.com`) pull from both live and Wayback, deduplicating cleanly by normalized canonical URL / title+date.
3. **Date-Based Hybrid Hosting Policy:**
   - Add `mirror_before_date` (default `2015-01-01`) and `activity_status` (`ACTIVE`, `DORMANT_LIVE`, `ARCHIVED_ONLY`) on `blogs`.
   - Save Markdown locally for pre-2015 posts even on live/dormant blogs so pre-2015 posts render in the clean local reader (`/posts/{id}`), while post-2015 active posts redirect out (`EXTERNAL_LINK`).

**Definition of Done (Sprint 1):**
- Existing `Əli Novruzov` and `Rasional` posts display recovered images locally via `/media/...` with zero broken image icons.
- At least 1 Blogspot site and 1 WordPress.com site from `SOURCES_BACKLOG.md` ingest cleanly with full history, images, and pre-2015 local mirroring.

---

### Sprint 2 — Coherent Tagging/Search, Unified Author Profiles & Feed Pagination
*Goal: Ground the database for clean discovery across 15+ blogs and hundreds/thousands of posts.*

1. **Coherent Canonical Topic / Tagging System:**
   - Flyway migration creating `topics` (`id`, `slug`, `name_az`, `description`, `display_order`) and `post_topics` (`post_id`, `topic_id`, `source`: `RULE` / `MANUAL` / `LLM`), keeping scraped `posts.tags` as raw provenance.
   - Define an initial curated Azerbaijani topic taxonomy (e.g., *Siyasət, Tarix, Ədəbiyyat, İqtisadiyyat, Cəmiyyət, Mədəniyyət, Fəlsəfə, Təhsil, Media, Kino & Musiqi, Fotoqrafiya, Fərdi esse*).
   - Implement rule-based tag/keyword mapper (`TopicClassifier`) that assigns canonical topics automatically on ingest + allows quick topic editing inside `/admin/triage`.
   - Add topic filter bar/pills on `/` and clickable topic chips on `/posts/{id}`.
2. **Upgraded Keyword Search (Phase 1.5 before pgvector):**
   - Enable PostgreSQL `pg_trgm` / weighted `tsvector` + `ILIKE` search across `title`, `excerpt`, `raw_text`, author name, and canonical topics, with relevance ranking and combined filters (`mode`, `source`, `topic`, `author`, `q`).
3. **Unified Author Profiles (`authors` & `/authors/{slug}`):**
   - Flyway migration creating `authors` (`id`, `display_name`, `slug`, `aliases TEXT[]`, `bio`, `avatar_url`, `external_links JSONB`, `private_contact_info JSONB`, `outreach_status`) and linking `posts.author_id` / `blogs.default_author_id`.
   - Automatically resolve authors across multiple domains (e.g., Elçin İmanov across `yaram-az.blogspot.com` + `doktormann.wordpress.com`; Natiq Ədilov across both domains; İlkin Hüseynli across `Rasional` + `BRI`).
   - Build clean editorial author profile page `GET /authors/{slug}` displaying bio, external profile links (e.g., Əhməd Muxtar's Facebook), and all their writings across sites.
   - Make author names clickable on homepage cards and reader pages.
4. **Homepage Pagination:**
   - Add clean editorial pagination (`?page=1`, `?page=2`, e.g., 24 or 30 posts/page) preserving all active filters (`mode`, `source`, `topic`, `q`).

**Definition of Done (Sprint 2):**
- Homepage supports pagination + filtering by mode, source, canonical topic, author, and fast keyword search.
- Multi-blog authors have unified `/authors/{slug}` pages showing all their posts across websites.

---

### Sprint 3 — Scale to 15+ Curated Sites, Contact Discovery & Production Deployment
*Goal: Reach launchable MVP content depth (~15 blogs) and harden the app for public hosting.*

1. **Onboard ~12 More Sites from `SOURCES_BACKLOG.md` (15+ Total):**
   - Select a balanced mix of Live Blogspot, Live WordPress.com, Photo Blog (`ahmedphoto.wordpress.com`), Multi-Author (`journaleast.wordpress.com`), and Wayback Archives (`ayukutopik`, `cavidqocali`, `doktormann`, `monoloq.com`, etc.).
   - Review and curate flagged posts in `/admin/triage`.
2. **Author Contact & Multi-Author Roster Discovery:**
   - Add an admin utility/scanner to extract `mailto:` and social links from each blog's About/Contact/sidebar pages into `authors.private_contact_info` (admin-only, never exposed publicly).
   - Export separate author rosters for multi-author sites (`journaleast.wordpress.com`, `mediamazar.com`, `parketinq.com`) and check ownership of `kritikaparat.wordpress.com`.
3. **Security & Production Deployment Hardening:**
   - Protect `/admin/**` with Spring Security form login / HTTP Basic (credentials via env vars `ADMIN_USER` / `ADMIN_PASSWORD`), keeping `/`, `/posts/**`, `/authors/**`, `/media/**`, and `/css/**` public.
   - Add production `Dockerfile` (multi-stage Maven build + JRE 21 slim) and `compose.prod.yaml` (app + `pgvector/pg17` + Caddy for automatic TLS/HTTPS + persistent volume or Cloudflare R2 for `/media`).
   - Add custom 404/error editorial pages, Open Graph meta tags for clean link sharing, and basic database backup script.

**Definition of Done (Sprint 3):**
- 15+ blogs ingested, curated, and browsable with images, topics, author profiles, and pagination.
- `/admin/**` requires authentication; app builds into a Docker image and deploys cleanly behind HTTPS.

---

### Sprint 4 — Post-MVP Intelligence & Retention (PRD Phase 2)
*Goal: Layer semantic discovery and reader retention on top of the live archive.*

1. **Multilingual Semantic Search (`pgvector` + Ollama `bge-m3`):**
   - Re-enable Spring AI Ollama auto-configuration, add `post_index` (`VECTOR(1024)` + HNSW cosine index), and combine semantic cosine similarity with keyword search for Azerbaijani agglutinative queries.
2. **Zero-Signup Recommendations:**
   - "Oxşar yazılar" (Similar Writings) at the bottom of `/posts/{id}` and personalized "Sizin üçün" (For You) based on `localStorage` reading history (`1.15x` boost for `FEATURED`).
3. **Newsletter Subscription:**
   - Minimalist email capture form (`subscribers` table) for periodic curated digests.
4. **Continue Onboarding Remaining Backlog:**
   - Gradually onboard the remaining ~60 blogs from `SOURCES_BACKLOG.md` (including LiveJournal and Tumblr strategies).

---

## How to Continue in a New Chat Window

Copy and paste a prompt like this to start the next session cleanly:

> *"Read `ROADMAP.md`, `PRD.md`, and `FEATURE_IDEAS.md`. Let's implement **Sprint 1** step by step, starting with image recovery & preservation (`media_assets` + Wayback/live image caching) and backfilling images for our 3 existing sites."*

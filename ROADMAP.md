# `azblog` Implementation Roadmap (Ordered Build Plan)

> **Purpose:** Self-contained handoff document listing what is already built and the exact order of upcoming sprints to reach a public MVP launch (15+ curated Azerbaijani blogs) and Phase 2 features.
>
> **Companion docs:**
> - [PRD.md](./PRD.md) — full product vision & core architecture
> - [SOURCES_BACKLOG.md](./SOURCES_BACKLOG.md) — 75 tracked Azerbaijani blog sources (5 fetched, 70 in backlog)
> - [FEATURE_IDEAS.md](./FEATURE_IDEAS.md) — deeper design notes & implementation status behind each feature
>
> **Milestone Documentation Rule:** After completing each major milestone or sprint, update `ROADMAP.md`, `SOURCES_BACKLOG.md`, `FEATURE_IDEAS.md`, and `PRD.md` with exact live database counts (sources, posts, unique authors, preserved images) and completion statuses.

---

## Current State (Completed — Phase 1 Vertical Slice + Sprint 1 + Sprint 2)

- **Stack:** Java 21, Spring Boot 4.2.0, PostgreSQL 17 (`pgvector/pgvector:pg17` + `pg_trgm` via `compose.yaml`), Flyway (`V1`–`V5`), Thymeleaf + custom editorial CSS (`editorial.css`), default port `8888` (`SERVER_PORT`).
- **Packages (`com.azblog.azblog_backend`):** `author`, `blog`, `ingestion`, `media`, `post`, `topic`, `triage`, `web`.
- **Working Ingestion Strategies:**
  - `RssIngestionStrategy` (ROME + Readability4J + `og:image`)
  - `WordPressApiIngestionStrategy` (`/wp-json/wp/v2/posts?_embed=1` + Yoast author/media + `exclude_url_patterns`)
  - `WaybackCdxIngestionStrategy` (CDX `collapse=urlkey`, multi-capture alternate-snapshot fallback via `findAlternateCaptures`, `wayback_to`, `include_url_patterns`, `pattern_limits`, per-site `content_selector`, Flexmark Markdown, per-article author extraction)
  - `BloggerAtomIngestionStrategy` (`/feeds/posts/default?alt=json&max-results=150&start-index=1` + combined Live + Wayback backfill via `archive_backfill: true`)
  - `WordPressComApiIngestionStrategy` (`https://public-api.wordpress.com/rest/v1.1/sites/{host}/posts/?number=100`)
- **Working Media Preservation, Extraction & Hybrid Hosting:**
  - Local SHA-256 content-addressed image storage under `./data/media`, served at `GET /media/{sha256}.{ext}` (`media_assets` table via Flyway `V4`), bounded Wayback/live worker pools (`MediaBackfillService`), Photon proxy unwrapping, query-stripping, and Wayback CDX prefix multi-capture image lookup (`MediaPreservationService` + `WaybackUrlResolver`).
  - Per-site `content_selector` rules in `sources.yaml` (Blogger `#Blog1 .post-body`, WordPress `article div.entry-content` / `div.post div.main`), expanded widget/boilerplate removal (`.PopularPosts`, `#related-posts`, comment threads, share bars), empty editor-link stripping, whole-article all-bold normalization, `<figure>`/`<figcaption>` WordPress gallery cleanup, and coherent reader image height bounds (`max-height: 520px`).
  - Pre-2015 hybrid hosting (`mirror_before_date: 2015-01-01` + `activity_status`: `ACTIVE`, `DORMANT_LIVE`, `ARCHIVED_ONLY`): active post-2015 blogs keep external links & hotlinks by policy; archived and pre-2015 mirrored posts store Markdown + local media under `/posts/{id}`.
- **Working Editorial & Discovery UI:**
  - Per-source `requires_triage` (`false` = auto-publish all; `true` = auto-publish posts passing `NoteworthyEvaluator`, hold short/wire-clipping posts as `PENDING` in `/admin/triage` with `review_reason`).
  - Clean 4-item public navigation (`Hamısı`, `Aktiv`, `Arxiv`, `Müəlliflər və Mənbələr`) with dedicated `GET /authors` directory listing all sources and unique authors, `/?author=...` feed filtering, and clickable author/source links on reader pages.
  - `/admin/triage` with searchable `Müəllif` filter dropdown (Azerbaijani diacritic folding), inline canonical topic checkbox editor (`POST /admin/triage/{id}/topics`), and per-post `Şəkilləri bərpa et` recovery (`POST /admin/triage/{id}/repair-media`), plus canonical author deduplication (`ContentExtractor.normalizeAuthor` & `AuthorResolutionService`).
- **Sprint 2 Discovery, Topics, Search & Unified Author Profiles:**
  - Flyway `V5` (`topics`, `post_topics`, `authors`, `blogs.default_author_id`, `posts.author_id`, `pg_trgm`, `az_normalize(TEXT)`, GIN trigram & weighted `tsvector` indexes).
  - 13 curated canonical Azerbaijani topics (`Siyasət`, `Cəmiyyət`, `İqtisadiyyat`, `Tarix`, `Ədəbiyyat`, `Mədəniyyət`, `Kino & Musiqi`, `Fəlsəfə`, `Təhsil`, `Media`, `Texnologiya`, `Fotoqrafiya`, `Fərdi esse`) populated by rule-based `TopicClassifier` on ingest and startup backfill (`495` assignments across `340/340` posts), with clickable topic pills on `/` and `/posts/{id}` and curator `MANUAL` overrides in `/admin/triage`.
  - Upgraded PostgreSQL keyword search (`FeedQueryRepository`: `az_normalize` + `pg_trgm` `word_similarity` + weighted `tsvector`/`ts_rank_cd` + `LIKE`) across title, excerpt, `raw_text`, author/aliases, and canonical topics, with combined filters (`mode`, `source`, `topic`, `author`, `q`) and editorial pagination (`24` posts/page).
  - Unified `authors` table seeded via `authors.yaml` (`AuthorSeeder` + `AuthorResolutionService` + `Sprint2BackfillRunner`) with dedicated `GET /authors/{slug}` profile pages (bio, active years, source badges, public external links, scoped topic filter, paginated writings; `private_contact_info` and `outreach_status` never exposed publicly).
- **Currently Onboarded Data (5 / 75 sources — 340 posts, 247 public, 93 triage, 230 mirrored bodies, 36 unified authors [33 public + 3 pre-seeded backlog], 495 topic assignments, 400 stored local images):**
  1. **Baku Research Institute** (`WORDPRESS_API`, `ACTIVE`, `EXTERNAL_LINK`) — **100** posts (`100` public, `23` unique authors; live hotlinks kept).
  2. **Əli Novruzov** (`WAYBACK_CDX`, `ARCHIVED_ONLY`, `ARCHIVED_MIRROR`) — **155** posts (`75` public, `80` in triage, `155` mirrored, `1` author, `46` stored / `53` failed images).
  3. **Rasional** (`WAYBACK_CDX`, `ARCHIVED_ONLY`, `ARCHIVED_MIRROR`) — **28** posts (`25` public, `3` in triage, `28` mirrored, `8` unique authors, `23` stored / `7` failed images).
  4. **İlkin Hacıyev** (`BLOGGER_ATOM` + `archive_backfill: true`, `DORMANT_LIVE`, hybrid pre-2015 mirror) — **17** posts (`13` public, `4` in triage, `16` mirrored, `1` author, `39` stored / `0` failed images).
  5. **Araz Yusubov** (`WORDPRESS_COM_API`, `ACTIVE`, hybrid pre-2015 mirror) — **40** posts (`34` public, `6` in triage, `31` pre-2015 mirrored, `1` author, `292` stored / `0` failed images).

---

## Ordered Build Plan

### Sprint 1 — Image Preservation, Live Blog Strategies & Pre-2015 Hybrid Hosting ✅ Completed
*Goal: Make sure images and all major blog platforms (Blogger, WordPress.com, combined live+Wayback) work cleanly BEFORE onboarding the next ~12 sites.*

1. **Image Recovery & Preservation (`media_assets`) — ✅ Done:**
   - [x] Flyway migration (`V4`) creating `media_assets` (`id`, `post_id`, `original_url`, `wayback_url`, `storage_key`, `content_type`, `sha256`, `is_cover`, `status`, `created_at`).
   - [x] Stopped stripping meaningful content `<img>` tags on archived/mirrored blogs; resolved Wayback images via `im_` plus Photon-unwrapping, query-stripping, and CDX prefix fallback across years (while skipping tracking pixels, favicons, and `gravatar.com/blavatar`).
   - [x] Downloaded & cached images locally under `./data/media` served via `GET /media/{sha256}.{ext}` (`LocalFileMediaStorage` + `MediaController`).
   - [x] Updated `MarkdownRendererService` safelist + CSS to allow `/media/...` `<img>` tags with responsive editorial `<figure>`/`<figcaption>` styling (`max-height: 520px`), stripped legacy gallery artifacts, and normalized all-bold text.
   - [x] Backfilled & preserved media for archived/pre-2015 sites (`Əli Novruzov`: 46 stored; `Rasional`: 23 stored; `İlkin Hacıyev`: 39 stored; `Araz Yusubov`: 292 stored; active post-2015 `Baku Research Institute` intentionally kept on live hotlinks) and added per-post **Şəkilləri bərpa et** recovery in `/admin/triage`.
2. **Additional Ingestion Strategies for Backlog Blogs — ✅ Done:**
   - [x] `BloggerAtomIngestionStrategy` (`BLOGGER_ATOM`): paginated Blogger JSON feed (`/feeds/posts/default?alt=json&max-results=150&start-index=1`).
   - [x] `WordPressComApiIngestionStrategy` (`WORDPRESS_COM_API`): `https://public-api.wordpress.com/rest/v1.1/sites/{host}/posts/?number=100`.
   - [x] Combined **Live + Wayback Backfill** mode (`archive_backfill: true`) deduplicating by normalized canonical URL (`.blogspot.<ccTLD>` canonicalization) and title+date, plus Wayback CDX multi-capture snapshot fallback and per-site `content_selector` rules.
3. **Date-Based Hybrid Hosting Policy & Author Discovery Baseline — ✅ Done:**
   - [x] Added `mirror_before_date` (`2015-01-01`) and `activity_status` (`ACTIVE`, `DORMANT_LIVE`, `ARCHIVED_ONLY`) on `blogs`.
   - [x] Stored local Markdown + media for pre-2015 posts on live/dormant blogs (`Araz Yusubov` 31/40, `İlkin Hacıyev` 16/17 including Wayback recovery), keeping post-2015 active posts on `EXTERNAL_LINK`.
   - [x] Added `/authors` directory (`Müəlliflər və Mənbələr`), public `/?author=...` feed filtering, and searchable `Müəllif` dropdown filter in `/admin/triage`.

**Definition of Done (Sprint 1):**
- [x] Archived and pre-2015 mirrored posts display recovered local images via `/media/...` with graceful removal of unrecoverable Wayback 404 assets (no broken image icons) and coherent reader proportions (`24/24` tests passing).
- [x] At least 1 Blogspot site (`İlkin Hacıyev`, 17 posts) and 1 WordPress.com site (`Araz Yusubov`, 40 posts) from `SOURCES_BACKLOG.md` ingested cleanly with history, preserved images (`39` and `292` stored), and pre-2015 local mirroring (`16` and `31` mirrored bodies).

---

### Sprint 2 — Coherent Tagging/Search, Unified Author Profiles & Feed Pagination ✅ Completed
*Goal: Ground the database for clean discovery across 15+ blogs and hundreds/thousands of posts.*

1. **Coherent Canonical Topic / Tagging System — ✅ Done:**
   - [x] Flyway migration (`V5`) creating `topics` (`id`, `slug`, `name_az`, `description`, `display_order`) and `post_topics` (`post_id`, `topic_id`, `source`: `RULE` / `MANUAL` / `LLM`), keeping scraped `posts.tags` as raw provenance.
   - [x] Seeded 13 curated Azerbaijani canonical topics (*Siyasət, Cəmiyyət, İqtisadiyyat, Tarix, Ədəbiyyat, Mədəniyyət, Kino & Musiqi, Fəlsəfə, Təhsil, Media, Texnologiya, Fotoqrafiya, Fərdi esse*).
   - [x] Implemented deterministic rule-based `TopicClassifier` + `TopicService` assigning topics automatically on ingest and startup backfill (`495` assignments across all `340` posts) + manual checkbox overrides in `/admin/triage` (`POST /admin/triage/{id}/topics`) preserved across re-classification.
   - [x] Added topic filter pills on `/` and clickable topic chips on `/posts/{id}`.
2. **Upgraded Keyword Search (Phase 1.5 before pgvector) — ✅ Done:**
   - [x] Enabled PostgreSQL `pg_trgm` + `IMMUTABLE az_normalize(TEXT)` + GIN trigram (`idx_posts_title_trgm`) and weighted `tsvector` (`idx_posts_fts`) indexes in `V5`.
   - [x] Implemented `FeedQueryRepository` combining `az_normalize`, `word_similarity`, `ts_rank_cd`, and `LIKE` across `title`, `excerpt`, `raw_text`, author name/aliases, and canonical topics, with relevance ranking and combined filters (`mode`, `source`, `topic`, `author`, `q`).
3. **Unified Author Profiles (`authors` & `/authors/{slug}`) — ✅ Done:**
   - [x] Flyway `V5` created `authors` (`id`, `display_name`, `slug`, `aliases TEXT[]`, `bio`, `avatar_url`, `external_links JSONB`, `private_contact_info JSONB`, `outreach_status`) and linked `posts.author_id` (`331/340` posts; `9` generic `briadmin` institutional posts cleanly fall back to `Baku Research Institute`) / `blogs.default_author_id`.
   - [x] Seeded cross-domain aliases & external links from `authors.yaml` (`AuthorSeeder`) and wired automatic cross-domain resolution (`AuthorResolutionService`, `Sprint2BackfillRunner`) across spelling/transliteration variants.
   - [x] Built `GET /authors/{slug}` editorial profile page (`authors/profile.html`) displaying bio, active years, source badges, public external links (e.g., Əhməd Muxtar's Facebook), scoped topic filters, and paginated writings across sites without exposing private contact fields.
4. **Homepage Pagination — ✅ Done:**
   - [x] Added `FeedPage` & editorial pagination (`?page=1`, `?page=2`, `24` posts/page) on `/` and `/authors/{slug}`, preserving all active filters (`mode`, `source`, `topic`, `author`, `q`).

**Definition of Done (Sprint 2):**
- [x] Homepage supports pagination (`24` posts/page) + filtering by mode, source, canonical topic, author, and fast diacritic-insensitive/fuzzy PostgreSQL keyword search (`34/34` tests passing).
- [x] Multi-blog authors have unified `/authors/{slug}` pages showing all their posts across websites (`36` unified `authors` records: `33` public + `3` pre-seeded backlog).

---

### Sprint 3 — Scale to 15+ Curated Sites, Contact Discovery & Production Deployment
*Goal: Reach launchable MVP content depth (~15 blogs) and harden the app for public hosting.*

1. **Onboard ~12 More Sites from `SOURCES_BACKLOG.md` (15+ Total):**
   - Select a balanced mix of Live Blogspot, Live WordPress.com, Photo Blog (`ahmedphoto.wordpress.com`), Multi-Author (`journaleast.wordpress.com`), and Wayback Archives (`ayukutopik`, `cavidqocali`, `doktormann`, `monoloq.com`, etc.).
   - Review and curate flagged posts in `/admin/triage`.
2. **Author Contact & Multi-Author Roster Discovery:**
   - Add an admin utility/scanner to extract `mailto:` and social links from each blog's About/Contact/sidebar pages into `authors.private_contact_info` (admin-only, never exposed publicly).
   - Export separate author rosters for multi-author sites (`journaleast.wordpress.com`, `mediamazar.com`, `parketinq.com`) and check ownership of `kritikaparat.wordpress.com`.
3. **Internal Cross-Post Link Preservation & Dead-Link Wayback Rescue (see `FEATURE_IDEAS.md` §7):**
   - Add a `post_links` table and render-time link rewriting in `MarkdownRendererService` (preserving original Markdown as provenance).
   - **Internal interconnectedness:** Resolve `<a href>` targets (including unwrapped Wayback URLs) against ingested `posts.canonical_url` via `UrlNormalizer.dedupKey` and route matching links directly to internal `/posts/{id}` pages (same tab) and blog homepages to `/?source={slug}`, enabling optional cross-post backlinks.
   - **Dead-link Wayback rescue:** Add an admin-triggered/background external link checker that probes outbound URLs (e.g., dead links like `https://azlogos.eu/yayi-olmayan-il/` in `/posts/177`) and rewrites broken links to their nearest Wayback Machine snapshot (`https://web.archive.org/web/{timestamp}/{url}`) with a subtle archival indicator.
4. **Mobile UX, Admin Editing, Security & Production Deployment Hardening:**
   - **Mobile-first responsive polish:** Optimize header/navigation (collapsible mobile menu + search bar), topic/source filter chips (horizontal scroll/wrap), feed cards, author profiles, reader typography/images, pagination, and `/admin/triage` touch targets for comfortable reading and curation on phones (`360px`–`430px` viewports).
   - **Admin tag & topic editing on published posts (see `FEATURE_IDEAS.md` §10):** Add an admin-only inline tag/topic editor directly on `/posts/{id}`, support editing raw `posts.tags` alongside canonical topics, and add keyword search (`?q=`) in `/admin/triage` to quickly locate published posts.
   - Protect `/admin/**` with Spring Security form login / HTTP Basic (credentials via env vars `ADMIN_USER` / `ADMIN_PASSWORD`), keeping `/`, `/posts/**`, `/authors/**`, `/media/**`, and `/css/**` public.
   - Add production `Dockerfile` (multi-stage Maven build + JRE 21 slim) and `compose.prod.yaml` (app + `pgvector/pg17` + Caddy for automatic TLS/HTTPS + persistent volume or Cloudflare R2 for `/media`).
   - Add custom 404/error editorial pages, Open Graph meta tags for clean link sharing, and basic database backup script.

**Definition of Done (Sprint 3):**
- 15+ blogs ingested, curated, and browsable with images, topics, author profiles, and pagination.
- Links between ingested posts route internally to `/posts/{id}`, and broken outbound links on archived posts automatically fall back to Wayback Machine snapshots where available.
- All public views (`/`, `/posts/{id}`, `/authors`, `/authors/{slug}`) render cleanly and are comfortable to read and navigate on mobile viewports without horizontal overflow.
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
4. **Optional Reader Accounts (Mark as Read, Likes & Cross-Device Sync — see `FEATURE_IDEAS.md` §9):**
   - Keep browsing/search zero-signup, while letting signed-up readers mark posts as **read** (`Oxundu`), **like** posts (`Bəyən`), view their personal reading/liked list, and sync `localStorage` history across devices (feeding likes as stronger signals into "Sizin üçün" recommendations).
5. **Continue Onboarding Remaining Backlog:**
   - Gradually onboard the remaining ~60 blogs from `SOURCES_BACKLOG.md` (including LiveJournal and Tumblr strategies).

---

## How to Continue in a New Chat Window

Copy and paste a prompt like this to start **Sprint 3** cleanly:

> *"Read `ROADMAP.md`, `SOURCES_BACKLOG.md`, `PRD.md`, and `FEATURE_IDEAS.md`. Sprint 1 and Sprint 2 are complete; let's implement **Sprint 3** step by step (onboard ~12 more sources from `SOURCES_BACKLOG.md` to reach 15+ blogs, build the admin-only author contact/multi-author roster discovery scanner, implement internal cross-post link rewriting + dead-link Wayback rescue, and harden Spring Security + Docker/HTTPS production deployment)."*

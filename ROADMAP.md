# `azblog` Implementation Roadmap (Ordered Build Plan)

> **Purpose:** Self-contained handoff document listing what is already built and the exact order of upcoming sprints to reach a public MVP launch (15+ curated Azerbaijani blogs) and Phase 2 features.
>
> **Companion docs:**
> - [PRD.md](./PRD.md) — full product vision & core architecture
> - [SOURCES_BACKLOG.md](./SOURCES_BACKLOG.md) — 75 tracked Azerbaijani blog sources (17 fetched, 58 in backlog)
> - [FEATURE_IDEAS.md](./FEATURE_IDEAS.md) — deeper design notes & implementation status behind each feature
>
> **Milestone Documentation Rule:** After completing each major milestone or sprint, update `ROADMAP.md`, `SOURCES_BACKLOG.md`, `FEATURE_IDEAS.md`, and `PRD.md` with exact live database counts (sources, posts, unique authors, preserved images) and completion statuses.

---

## Current State (Completed — Phase 1 Vertical Slice + Sprint 1 + Sprint 2; Sprint 3 in progress)

- **Stack:** Java 21, Spring Boot 4.2.0, PostgreSQL 17 (`pgvector/pgvector:pg17` + `pg_trgm` via `compose.yaml`), Flyway (`V1`–`V8`), Thymeleaf + custom editorial CSS (`editorial.css`), default port `8888` (`SERVER_PORT`).
- **Packages (`com.azblog.azblog_backend`):** `author`, `blog`, `ingestion`, `link`, `media`, `post`, `topic`, `triage`, `web`.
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
- **Currently Onboarded Data (17 / 75 sources — 1,727 posts, 955 public, 769 in triage, 3 rejected, 1,482 mirrored bodies, 44 unified authors, 2,070 topic assignments, 1,365 stored local images, 1,501 tracked outbound links — live DB, `2026-12-15`):**
  1. **Baku Research Institute** (`WORDPRESS_API`, `ACTIVE`, `EXTERNAL_LINK`) — **100** posts (`100` public, `23` authors; live hotlinks kept).
  2. **Əli Novruzov** (`WAYBACK_CDX`, `ARCHIVED_ONLY`) — **155** posts (`81` public, `73` triage).
  3. **Rasional** (`WAYBACK_CDX`, `ARCHIVED_ONLY`, `wayback_to: 20220301`) — **28** posts (`25` public, `2` triage).
  4. **İlkin Hacıyev** (`BLOGGER_ATOM` + Wayback, `DORMANT_LIVE`) — **17** posts (`13` public, `4` triage).
  5. **Araz Yusubov** (`WORDPRESS_COM_API`, `ACTIVE`, hybrid) — **40** posts (`38` public, `2` triage).
  6. **Ülvi Həsənli** (`hipermilli.blogspot.com`, Blogger + Wayback ✅) — **32** posts (`23` public, `9` triage).
  7. **Altay Göyüşov** (Blogger + Wayback ✅ `+1` recovered) — **5** posts (`4` public, `1` triage).
  8. **Flying Carpets and Broken Pipelines** (*Arzu Qeybulla*, Blogger, Wayback ⏳) — **653** posts (`423` public, `230` triage).
  9. **AmateurGourmets** (Blogger + Wayback ✅) — **20** posts (`20` public).
  10. **Arif Hacılı** (Blogger + Wayback ✅ `+3` recovered) — **9** posts (`3` public, `6` triage).
  11. **Bəs bunu bilirdin mi?** (Blogger + Wayback ✅) — **18** posts (`15` public, `3` triage).
  12. **Cavanşir Ağamalıyev** (Blogger + Wayback ✅) — **16** posts (`6` public, `10` triage).
  13. **Elçin İmanov (Yaram-az)** (Blogger + Wayback ✅) — **20** posts (`14` public, `6` triage).
  14. **Erkin Qədirli** (Blogger + Wayback ✅ `+1`, short-feed fallback) — **29** posts (`26` public, `3` triage).
  15. **Firudin Allahverdi** (Blogger + Wayback ✅ `+2`, `ACTIVE`, short-feed fallback) — **71** posts (`42` public, `29` triage).
  16. **Janice in Baku** (Blogger, Wayback ⏳) — **311** posts (`80` public, `230` triage).
  17. **Kənan Kərimzadə** (Blogger, short-feed fallback, Wayback ⏳) — **203** posts (`42` public, `161` triage).
- **Added after Sprint 2:** Flyway `V6` (`curated_at` for feed freshness), `V7` (`post_links`), `V8` (canonical URL percent-encoding repair); two-pass feed ranking; internal link preservation + Wayback dead-link rescue; mobile-first reader/feed; Blogger short-feed fallback; Wayback `archive_backfill` for small blogs.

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

### Sprint 3 — Scale to 15+ Curated Sites, Link Preservation, Mobile & Production Deployment — 🚧 In Progress
*Goal: Reach launchable MVP content depth (~15 blogs) and harden the app for public hosting.*

1. **Onboard ~12 More Sites from `SOURCES_BACKLOG.md` (15+ Total) — ✅ Target reached (17 sources):**
   - [x] 12 Blogspot/Blogger blogs onboarded in batches of 3–5 (`Ülvi Həsənli`, `Altay Göyüşov`, `Flying Carpets and Broken Pipelines`, `AmateurGourmets`, `Arif Hacılı`, `Bəs bunu bilirdin mi?`, `Cavanşir Ağamalıyev`, `Elçin İmanov (Yaram-az)`, `Erkin Qədirli`, `Firudin Allahverdi`, `Janice in Baku`, `Kənan Kərimzadə`), with canonical author names taken from `SOURCES_BACKLOG.md`.
   - [x] Wayback `archive_backfill` run on every smaller blog (recovered deleted posts for `Altay Göyüşov` +1, `Arif Hacılı` +3, `Erkin Qədirli` +1, `Firudin Allahverdi` +2). Still pending: `Flying Carpets and Broken Pipelines` (653 posts, deliberately skipped), `Janice in Baku`, `Kənan Kərimzadə`.
   - [x] Hijacked/repurposed domain detected and withheld (`arazbayram.blogspot.com` → English architecture blog since 2015-10-01; moved to Wayback section).
   - [x] Blogger **short-feed fallback**: when a blog's feed only returns ~50-word summaries (`Erkin Qədirli`, `Firudin Allahverdi`, `Kənan Kərimzadə`), the full live article HTML is fetched and extracted.
   - [ ] Still to cover for the balanced mix: Live WordPress.com / LiveJournal blogs, the photo blog (`ahmedphoto.wordpress.com`), multi-author sites (`journaleast.wordpress.com`), and Wayback-only archives (`ayukutopik`, `cavidqocali`, `doktormann`, `monoloq.com`, `arazbayram.blogspot.com` pre-2015, etc.).
   - [ ] Keep reviewing flagged posts in `/admin/triage` (curator checks posts daily and fixes along the way).
2. **Author Contact & Multi-Author Roster Discovery — ⏳ Not started:**
   - Add an admin utility/scanner to extract `mailto:` and social links from each blog's About/Contact/sidebar pages into `authors.private_contact_info` (admin-only, never exposed publicly).
   - Export separate author rosters for multi-author sites (`journaleast.wordpress.com`, `mediamazar.com`, `parketinq.com`) and check ownership of `kritikaparat.wordpress.com`.
3. **Internal Cross-Post Link Preservation & Dead-Link Wayback Rescue (`FEATURE_IDEAS.md` §7) — ✅ Done:**
   - [x] Flyway `V7` `post_links`; `PostLinkService` resolves links (Wayback prefix unwrapped, `UrlNormalizer.dedupKey`) to internal `/posts/{id}` and `/?source={slug}`; taxonomy links (`/tag/`, `/category/`) on ingested blogs route to `/?source={slug}&q={term}`; render-time rewriting in `MarkdownRendererService` leaves stored Markdown untouched; backlinks (`Bu yazıya istinad edənlər`) on `/posts/{id}`.
   - [x] `ExternalLinkCheckService`: two-phase checker (parallel HTTP probes, then polite sequential Wayback Availability/CDX rescue; rate-limited URLs stay `UNCHECKED`), manual redirect unwrapping (shortlinks such as `bit.ly`) with SSRF guard on every hop, 60-day re-check TTL. Admin buttons `Daxili keçidləri yenilə` and `Ölü keçidləri yoxla (Wayback)`.
   - [x] First audit (5-blog stage): `1,501` links → `1,126` live, `171` internal, `165` Wayback-rescued, `39` dead/unarchived (97.4% resolve to a working destination).
   - [x] **Decision:** link resolution is **no longer run automatically after every ingest**; the curator runs it on demand from `/admin/triage` and relies on daily review feedback. Links for the 12 newly added blogs have not been re-resolved yet.
   - [x] `V8` + `UrlNormalizer` fix: stopped double/triple percent-encoding (`%25C9%2599`) that had corrupted 31 `posts.canonical_url` values.
4. **Two-Pass Feed Ranking — ✅ Done (`FEATURE_IDEAS.md` §11):** Flyway `V6` `curated_at`, `FeedRankingService` (BaseScore + greedy source-diversity decay), stable daily pagination.
5. **Mobile UX — ✅ Implemented (needs real-device QA, `FEATURE_IDEAS.md` §8):** collapsible header menu + full-width search, horizontally scrollable topic pills, 44px touch targets, 17px reader typography with edge-to-edge images and scrollable tables, stacked admin triage actions.
6. **Zero-Signup `Sonra oxu` Bookmarks — ⏳ Planned (`FEATURE_IDEAS.md` §12 Phase A):** `localStorage` bookmark button on cards and `/posts/{id}`, `/saved` page, saved blogs/authors, export/import.
7. **Admin Editing, Security & Production Deployment Hardening — ✅ Done:**
   - **Admin tag & topic editing on published posts (`FEATURE_IDEAS.md` §10):** inline tag/topic editor on `/posts/{id}`, raw `posts.tags` editing, `?q=` search in `/admin/triage` (inline reader editor done; `?q=` in `/admin/triage` optional follow-up).
   - Protected `/admin/**` with Spring Security form login (`/admin/login`) + HTTP Basic (`ADMIN_USER` / `ADMIN_PASSWORD`, strong-password enforcement in `prod` profile), gated `.reader-triage-bar`, non-public posts, and admin header/empty-state links behind `ROLE_ADMIN`, and preserved CSRF protection on all admin POST actions while keeping `/`, `/posts/**`, `/authors/**`, `/saved`, `/api/posts/batch`, `/media/**`, and `/css/**` public.
   - Production `Dockerfile` (multi-stage Maven build + layered JRE 21 slim, non-root `azblog` user), `docker-compose.prod.yml` (app + `pgvector/pg17` + Caddy automatic HTTPS + `pg-backup`), `application-prod.yml`, and `deploy/Caddyfile`.
   - Custom editorial 404/500/403/fallback error pages, OpenGraph/Twitter/canonical/robots meta tags + `robots.txt`/`favicon.svg`, and automated daily/weekly PostgreSQL backup + restore scripts (`deploy/backup/`).
8. **Scaling follow-ups noted during onboarding:** background job + progress for `check-external` and `resolveAll` once ~2,000+ mirrored posts, raise `FeedQueryRepository.MAX_RANKED_POOL` (1,500) beyond ~1,500 public posts, per-source error isolation/scheduled ingestion runs, LiveJournal strategy.

**Definition of Done (Sprint 3):**
- [x] 15+ blogs ingested and browsable with images, topics, author profiles, and pagination (17 live).
- [x] Links between ingested posts route internally to `/posts/{id}`, and broken outbound links fall back to Wayback snapshots where available.
- [x] Public views are comfortable on mobile viewports (pending real-device QA).
- [x] `/admin/**` requires authentication; app builds into a Docker image and deploys cleanly behind HTTPS.

---

### Sprint 4 — Post-MVP Intelligence & Retention (PRD Phase 2)
*Goal: Layer semantic discovery and reader retention on top of the live archive.*

1. **Multilingual Semantic Search (`pgvector` + Ollama `bge-m3`):**
   - Re-enable Spring AI Ollama auto-configuration, add `post_index` (`VECTOR(1024)` + HNSW cosine index), and combine semantic cosine similarity with keyword search for Azerbaijani agglutinative queries.
2. **Personalized Recommendations (swap into the existing two-pass feed):**
   - "Oxşar yazılar" (Similar Writings) at the bottom of `/posts/{id}` and personalized "Sizin üçün" (For You) based on `localStorage` reading history and bookmarks. Replace `FeedRankingService.baseScore()` with `cosineSimilarity(userProfile, postEmbedding)` and keep the Pass 2 diversity re-ranker untouched.
3. **Newsletter Subscription:**
   - Minimalist email capture form (`subscribers` table) for periodic curated digests.
4. **Optional Reader Accounts — Read, Like & Synced Saved Lists (see `FEATURE_IDEAS.md` §9 & §12 Phase B):**
   - Keep browsing/search zero-signup, while letting signed-up readers mark posts as **read** (`Oxundu`), **like** (`Bəyən`), keep a **synced `Sonra oxu` reading list** and **followed blogs/authors**, and import their `localStorage` bookmarks on sign-up (likes and saves feed "Sizin üçün" as stronger signals).
5. **Continue Onboarding Remaining Backlog:**
   - Gradually onboard the remaining ~58 blogs from `SOURCES_BACKLOG.md` (including LiveJournal and Tumblr strategies).

---

## How to Continue in a New Chat Window

Copy and paste a prompt like this to continue cleanly:

> *"Read `ROADMAP.md`, `SOURCES_BACKLOG.md`, `PRD.md`, and `FEATURE_IDEAS.md`. Sprint 1 and Sprint 2 are complete and most of Sprint 3 content/link/mobile work is done (17 sources live). Next: onboard the remaining Live WordPress.com/LiveJournal and Wayback-only sources, build the admin-only author contact/multi-author roster scanner, ship zero-signup `Sonra oxu` bookmarks (`FEATURE_IDEAS.md` §12), and harden Spring Security + Docker/HTTPS deployment."*
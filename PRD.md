# Product Requirements Document (PRD): Azerbaijani Blog Aggregator (MVP)

## 1. Project Overview

This project is a curated Azerbaijani blog aggregator and digital archive designed to make obscure, rare, and insightful Azerbaijani writings easily searchable, discoverable, and readable.

The platform solves two core problems:

1. **Discovery without traffic theft:** Active independent blogs are indexed for search and recommendations, but readers are sent directly to the original site via outbound links.
2. **Preservation of vanished blogs:** Defunct blogs that only survive on the Wayback Machine are extracted, cleaned, and hosted as readable Markdown mirrors with clear attribution and links back to the original Archive.org snapshots.

The MVP prioritizes a working end-to-end pipeline—ingestion, editorial curation, Azerbaijani semantic search, zero-signup recommendations, and basic newsletter collection—over visual polish or advanced automation.

## 2. Core Principles & Constraints

* **Per-source editorial control & automated "not-worthy" filtering:**
    * By default (`requires_triage: false`), all newly ingested posts from trusted sources (e.g., `Baku Research Institute`) are automatically set to `PUBLISHED` and appear on the public feed immediately.
    * For sources marked `requires_triage: true` in `sources.yaml` (e.g., archival personal blogs like `alinovruzov.com` that mix short news clippings with full essays), every post is saved in full to PostgreSQL (and `archived_bodies`) and evaluated by the **Post Quality Filter**:
        * **Passes filter (`flagged_for_review: false`):** Automatically set to `PUBLISHED` and shown on the public site immediately.
        * **Deemed potentially not worthy (`flagged_for_review: true` + `review_reason`):** Held in `/admin/triage` as `PENDING` so the editor can review the flagged items and decide whether to `Publish`, `Feature`, or `Reject`.
        * **Signals that flag a post as potentially not worthy:** Short length (`< 150` words), brief wire-news clippings opening with news-agency attributions (`verdiyi xəbərə görə`, `APA`, `Lent.az`, `Trend`, `Day.az`), or thin non-essay snippets (`< 220` words without multi-paragraph structure or essay/cultural tags).
        * *(Phase 2 enhancement: combine these structural rules with local LLM / embedding quality scoring.)*
* **Strict hosting split:**
    * `EXTERNAL_LINK`: Used for all live/active blogs. Only metadata, a short excerpt, and an outbound link are displayed publicly. Full text is stored internally solely for search indexing and embeddings.
    * `ARCHIVED_MIRROR`: Used strictly for dead/Wayback-only blogs. Clean Markdown content is rendered on the platform with an attribution banner (original author, publication date, original URL, and Wayback Machine snapshot URL).
* **Data-driven source onboarding:** Per-blog layouts, feed paths, and URL filters are never hardcoded in application logic or this PRD. They live in a `sources.yaml` seed file and the `blogs` table.
* **Zero-signup personalization:** Users can search, read, and receive personalized recommendations without creating an account. Read/click history is stored client-side in `localStorage`.
* **No UI/design specification:** Frontend views should be functional, unstyled or minimally structured HTML/components. Visual design will be handled separately after the MVP works.

## 3. MVP Scope

### In Scope (Build Now)

* **Source Registry (`sources.yaml` -> `blogs` table):** Seed and manage an initial list of live blogs (RSS/Atom) and Wayback-only blogs.
* **Strategy-Based Ingestion Pipeline:**
    * `RssIngestionStrategy`: Parses RSS/Atom feeds (e.g., `/rss`) and extracts full text for internal indexing.
    * `WordPressApiIngestionStrategy`: Queries paginated WordPress REST APIs (`/wp-json/wp/v2/posts?_embed=1`) to backfill historical articles, cover images, authors, and tags without per-page scraping, respecting `exclude_url_patterns` (e.g., `/en/`).
    * `WaybackCdxIngestionStrategy`: Queries the Wayback CDX API for archived URLs, filters non-post paths, fetches raw snapshots politely, extracts clean article HTML, and converts it to Markdown.
    * **Two-tier extraction:** Generic readability extraction by default; optional per-blog CSS selector overrides via `extraction_config` (`jsonb`) only when a site's layout breaks.
* **Editorial Triage Queue:** A basic private admin view/API to review `pending` posts, mark them as `published`, `featured`, or `rejected`, and optionally add a short `curator_note`.
* **Embeddings & Search:** Multilingual vector embeddings generated for all `published` and `featured` posts to support Azerbaijani semantic search + keyword fallback.
* **Recommendation Engine:**
    * Item-to-item "Similar Writings" on every post.
    * Personalized "For You" feed based on `post_id`s stored in the user's `localStorage`.
* **Minimal Web App:**
    * Public feed of `published` and `featured` posts.
    * Search bar.
    * Dedicated reader route for `ARCHIVED_MIRROR` posts.
    * Newsletter email subscription form (stores email in DB).

* **Implemented beyond the original MVP scope (see `ROADMAP.md` for status):**
    * Blogger (`BLOGGER_ATOM`), WordPress.com (`WORDPRESS_COM_API`) and combined live + Wayback (`archive_backfill`) ingestion, with Blogger short-feed full-page fallback.
    * Date-based hybrid hosting (`mirror_before_date`, `activity_status`) and content-addressed local image preservation (`media_assets`, `/media/{sha256}.{ext}`).
    * Canonical topics, diacritic-insensitive PostgreSQL search, unified author profiles (`/authors/{slug}`).
    * Two-pass feed ranking (`curated_at` freshness + daily jitter + per-source diversity decay) so prolific blogs and old archive posts coexist on the homepage.
    * Internal cross-post links, backlinks, and Wayback rescue of dead outbound links (`post_links`).
    * Mobile-first reader and feed experience.
* **Planned next:** zero-signup **`Sonra oxu` bookmarks** — readers save posts and follow blogs/authors in `localStorage` (`/saved` page, export/import), later synced via optional accounts (`FEATURE_IDEAS.md` §12); author contact discovery (admin-only); admin tag editing; Spring Security for `/admin/**`; Docker/HTTPS deployment.
### Out of Scope (Post-MVP)

* Mandatory user accounts. *(Optional reader accounts with mark-as-read, likes, and a synced `Sonra oxu` library are planned for Sprint 4 / Phase 2 — see `FEATURE_IDEAS.md` §9 & §12 and `ROADMAP.md`.)*
* Automated email newsletter sending/campaigns (for MVP, just collect subscriber emails).
* Automated LLM pre-scoring or ML taste classifiers.
* Fully automated/scheduled link-rot monitoring. *(Internal cross-post link rewriting and admin-triggered dead-link Wayback rescue are implemented — see `FEATURE_IDEAS.md` §7.)*
* Cloud object storage for media (local content-addressed disk storage under `./data/media` is implemented; S3/R2 comes with production deployment).
* Native mobile apps. *(A mobile-first responsive web reader/feed is implemented — see `FEATURE_IDEAS.md` §8.)*

## 4. Tech Stack

* **Backend:** Java 21+, Spring Boot 4.1.x (or 4.2.x), Spring Web, Spring Data JPA, Spring Scheduling (`@Scheduled`)
* **Database & Migrations:** PostgreSQL 16+ with `pgvector` extension, Flyway, Hypersistence Utils (`PostgreSQLVectorType` for mapping `vector` to `float[]`)
* **Ingestion & Extraction:**
    * **ROME** (`com.rometools:rome`) for RSS/Atom parsing
    * **Spring `RestClient`** for Wayback CDX API and HTTP fetching
    * **Readability4J** (`net.dankito.readability4j:readability4j`) for generic main-content extraction
    * **Jsoup** for optional CSS-selector overrides and HTML sanitization
    * **Flexmark** (`com.vladsch.flexmark:flexmark-html2md-converter`) for HTML-to-Markdown conversion
* **Embeddings:** **Spring AI** (`EmbeddingModel`) connected to local **Ollama** running `bge-m3` (1024 dimensions, strong Azerbaijani support)
* **Frontend:** Minimal Next.js (App Router) or React/Vite SPA consuming the Spring Boot REST API

## 5. Source Configuration Contract (`sources.yaml`)

Initial blogs are defined in `src/main/resources/sources.yaml` and synced into the `blogs` table on startup (or via a seed runner):

```yaml
sources:
  - name: "Example Active Blog"
    author: "Author Name"
    baseUrl: "https://example.az"
    feedUrl: "https://example.az/rss"
    ingestMethod: RSS
    hostingMode: EXTERNAL_LINK

  - name: "Example Vanished Blog"
    author: "Author Name"
    baseUrl: "oldblog.az"
    ingestMethod: WAYBACK_CDX
    hostingMode: ARCHIVED_MIRROR
    requiresTriage: true
    extractionConfig:
      excludeUrlPatterns:
        - "/tag/"
        - "/category/"
        - "/page/"
        - "/wp-admin/"
      # Optional Tier-2 overrides (only add if Readability4J fails on this blog):
      # contentSelector: "div.post-body"
      # dateSelector: "span.entry-date"
```

## 6. Database Schema (Managed via Flyway)

### `blogs`

| Column | Type | Description |
| :--- | :--- | :--- |
| `id` | `BIGSERIAL PRIMARY KEY` | Unique blog ID |
| `name` | `TEXT NOT NULL` | Blog title |
| `author` | `TEXT` | Author name (if known) |
| `base_url` | `TEXT UNIQUE NOT NULL` | Original domain/URL |
| `feed_url` | `TEXT` | RSS/Atom feed URL (if live) |
| `ingest_method` | `TEXT NOT NULL` | `'RSS'` or `'WAYBACK_CDX'` |
| `hosting_mode` | `TEXT NOT NULL` | `'EXTERNAL_LINK'` or `'ARCHIVED_MIRROR'` |
| `extraction_config` | `JSONB` | Optional URL filters and Tier-2 CSS selector overrides |
| `last_crawled_at` | `TIMESTAMPTZ` | Last successful ingestion run |

### `posts`

| Column | Type | Description |
| :--- | :--- | :--- |
| `id` | `BIGSERIAL PRIMARY KEY` | Unique post ID |
| `blog_id` | `BIGINT REFERENCES blogs(id)` | Parent blog |
| `title` | `TEXT NOT NULL` | Post title |
| `slug` | `TEXT UNIQUE NOT NULL` | URL-safe slug (used for mirrored reader routes) |
| `canonical_url` | `TEXT UNIQUE NOT NULL` | Original post URL |
| `wayback_url` | `TEXT` | Direct Archive.org snapshot URL (if archived) |
| `published_at` | `TIMESTAMPTZ` | Original publication date |
| `excerpt` | `TEXT` | Short 2–3 sentence preview |
| `curator_note` | `TEXT` | Optional editorial note written during triage |
| `word_count` | `INT` | Word count of extracted text |
| `tags` | `TEXT[]` | Array of topic tags |
| `curation_status` | `TEXT DEFAULT 'PENDING'` | `'PENDING'`, `'PUBLISHED'`, `'FEATURED'`, `'REJECTED'` |
| `created_at` | `TIMESTAMPTZ DEFAULT NOW()` | Ingestion timestamp |

### `archived_bodies`

| Column | Type | Description |
| :--- | :--- | :--- |
| `post_id` | `BIGINT PRIMARY KEY REFERENCES posts(id) ON DELETE CASCADE` | Linked post |
| `body_markdown` | `TEXT NOT NULL` | Cleaned Markdown for `ARCHIVED_MIRROR` posts |
| `wayback_timestamp` | `TEXT` | Snapshot timestamp from CDX API (`yyyyMMddhhmmss`) |

### `post_index`

| Column | Type | Description |
| :--- | :--- | :--- |
| `post_id` | `BIGINT PRIMARY KEY REFERENCES posts(id) ON DELETE CASCADE` | Linked post |
| `raw_text` | `TEXT NOT NULL` | Plain text used internally for search/embeddings (never exposed publicly for external links) |
| `embedding` | `VECTOR(1024)` | Normalized `bge-m3` vector with HNSW cosine index (`vector_cosine_ops`) |

### `subscribers`

| Column | Type | Description |
| :--- | :--- | :--- |
| `id` | `BIGSERIAL PRIMARY KEY` | Unique subscriber ID |
| `email` | `TEXT UNIQUE NOT NULL` | Subscriber email |
| `created_at` | `TIMESTAMPTZ DEFAULT NOW()` | Signup timestamp |

## 7. Backend Architecture & Ingestion Design

Model ingestion using the **Strategy Pattern** so adding new source types later requires zero changes to the orchestrator:

* `IngestionStrategy` interface:
    * `boolean supports(IngestMethod method)`
    * `List<RawPost> fetch(Blog blog)`
* `RssIngestionStrategy` (`@Component`): Parses `blog.feedUrl` with ROME. If the feed only contains a short snippet, fetches the article URL via `RestClient` and extracts full text with Readability4J.
* `WaybackCdxIngestionStrategy` (`@Component`):
    1. Calls `http://web.archive.org/cdx/search/cdx?url={baseUrl}/*&output=json&filter=statuscode:200&filter=mimetype:text/html&collapse=urlkey`.
    2. Filters out URLs matching `extraction_config.excludeUrlPatterns`.
    3. Iterates through remaining URLs with a 1.5–2 second polite delay, fetching `https://web.archive.org/web/{timestamp}id_/{original_url}`.
    4. Extracts article HTML via Readability4J (or `extraction_config.contentSelector` via Jsoup if configured), strips broken `<img>` tags, and converts to Markdown via Flexmark.
* `IngestionOrchestrator` (`@Service`): Injects `List<IngestionStrategy>`, deduplicates against existing `canonical_url`s, persists new posts as `PENDING`, and can be triggered via a manual admin endpoint or `@Scheduled` job.

## 8. API Endpoints

### Public Endpoints

* `GET /api/posts` — Paginated list of `PUBLISHED` and `FEATURED` posts. Supports filtering by `tag`, `blogId`, and `status=FEATURED`.
* `GET /api/posts/{slug}` — Returns post metadata. If `hostingMode == ARCHIVED_MIRROR`, also returns `bodyMarkdown` and Wayback provenance fields.
* `GET /api/search?q={query}` — Embeds `q` via Spring AI `EmbeddingModel` and runs `pgvector` cosine similarity (`<=>`) against `post_index.embedding` (filtered to `PUBLISHED`/`FEATURED`), combined with basic `ILIKE` title/text matching.
* `GET /api/posts/{id}/similar` — Returns top 5 nearest-neighbor posts by cosine similarity.
* `POST /api/recommend` — Accepts `{ "readPostIds": [1, 5, 12], "limit": 10 }`. Fetches embeddings for the last 5 `readPostIds`, queries nearest neighbors for each, deduplicates, excludes already-read IDs, applies a small score boost (`1.15x`) to `FEATURED` posts, and returns ranked results.
* `POST /api/subscribe` — Accepts `{ "email": "..." }`, validates format, and inserts into `subscribers`.

### Admin / Curation Endpoints (Protected by `X-Admin-Key` header for MVP)

* `POST /api/admin/ingest/{blogId}` — Manually triggers `IngestionOrchestrator` for a specific blog (useful for testing).
* `GET /api/admin/triage` — Returns `PENDING` posts along with their `rawText` preview and metadata.
* `PATCH /api/admin/posts/{id}` — Updates `curationStatus`, `curatorNote`, and `tags`. When moving to `PUBLISHED` or `FEATURED`, computes and saves the `post_index.embedding` if missing.

## 9. Step-by-Step MVP Build Plan (For AI Agent Execution)

### Step 1: Local Infrastructure & Spring Boot Setup

1. Create a `docker-compose.yml` running:
    * PostgreSQL with `pgvector` (`pgvector/pgvector:pg16`)
    * Ollama (`ollama/ollama:latest`) with `bge-m3` pulled (`ollama pull bge-m3`)
2. Configure `application.yml` (datasource, Flyway, Spring AI Ollama embedding model, `app.admin-key`).
3. Create Flyway migration `V1__init_schema.sql` enabling `CREATE EXTENSION IF NOT EXISTS vector;` and creating the 5 tables + HNSW index.
4. Implement JPA entities, repositories, and a `CommandLineRunner` that loads `sources.yaml` into `blogs`.

### Step 2: Ingestion Pipeline

1. Implement `IngestionStrategy`, `RssIngestionStrategy`, `WaybackCdxIngestionStrategy`, and `IngestionOrchestrator`.
2. Expose `POST /api/admin/ingest/{blogId}` and test ingesting 1 live `/rss` blog and 1 Wayback-only blog.
3. Verify UTF-8 handling for Azerbaijani characters (`ə`, `ğ`, `ş`, `ç`, `ö`, `ü`, `ı`) and inspect extracted Markdown in `archived_bodies`.

### Step 3: Embeddings & Search

1. Implement `EmbeddingService` using Spring AI's `EmbeddingModel` (`title + "\n" + rawText`).
2. Wire embedding generation into `PATCH /api/admin/posts/{id}` when a post is approved (`PUBLISHED` or `FEATURED`).
3. Implement native `pgvector` cosine-similarity queries for `/api/search`, `/api/posts/{id}/similar`, and `/api/recommend`.

### Step 4: Public & Admin REST Controllers

1. Implement all endpoints in Section 8 with clean DTOs (never leak `post_index.raw_text` on public endpoints).
2. Add a simple servlet filter or interceptor enforcing `X-Admin-Key` on `/api/admin/**`.

### Step 5: Minimal Functional Frontend

1. **Home / Feed View:** Lists `PUBLISHED`/`FEATURED` posts. Clicking an `EXTERNAL_LINK` post logs `postId` to `localStorage` (`read_history`) and opens `canonicalUrl` in a new tab. Clicking an `ARCHIVED_MIRROR` post logs `postId` and navigates to `/read/{slug}`.
2. **For You Section:** Reads `read_history` from `localStorage` and calls `POST /api/recommend`.
3. **Search Bar:** Calls `GET /api/search?q=...` and renders results.
4. **Archived Reader View (`/read/{slug}`):** Renders `bodyMarkdown`, displays the provenance banner (author, date, original URL, Wayback link), and lists "Similar Writings".
5. **Newsletter Form:** Simple email input + submit button calling `POST /api/subscribe`.
6. **Basic Admin Triage Page (`/admin/triage`):** Prompts for `X-Admin-Key`, displays `PENDING` posts one by one with Approve (`PUBLISHED`), Feature (`FEATURED` + `curatorNote`), and Reject (`REJECTED`) actions.

## 10. Definition of Done (MVP Verification)

* [ ] At least 1 live `/rss` blog and 1 Wayback-only blog are successfully ingested into PostgreSQL via `sources.yaml` *(currently 17 blogs live across `WORDPRESS_API`, `WAYBACK_CDX`, `BLOGGER_ATOM`, and `WORDPRESS_COM_API` — 1,727 posts; raw RSS blog TBD)*.
* [x] Posts can be reviewed and approved/rejected via `/admin/triage`.
* [ ] Azerbaijani search queries return semantically relevant posts even when exact word suffixes differ *(upgraded PostgreSQL `pg_trgm` + `az_normalize` + weighted `tsvector` keyword search implemented in Sprint 2; `pgvector` semantic search is Sprint 4 / Phase 2)*.
* [ ] Clicking 2–3 posts updates `localStorage` and dynamically changes the "For You" recommendations without signing up *(Sprint 4 / Phase 2)*.
* [x] Live blog links open externally; Wayback blog links render cleanly as local Markdown with attribution.
* [ ] Submitting an email in the newsletter form persists to the `subscribers` table *(Sprint 4 / Phase 2)*.
* [ ] Readers can save posts and blogs to read later without signing up (`Sonra oxu`, `/saved`) *(Sprint 3 Phase A, `FEATURE_IDEAS.md` §12)*.

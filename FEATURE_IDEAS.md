# `azblog` Feature Ideas & Future Architecture Notes

A living roadmap for product ideas, editorial policies, and technical design decisions beyond Phase 1.

---

## 1. Date-Based Hybrid Hosting Policy (Pre-2015 Local Mirror vs. Post-2015 Redirect) — ✅ Implemented (Sprint 1)

### Idea
- Many Azerbaijani blogs are technically still "live" (accessible at their original Blogspot/WordPress URLs), but have been dormant for a decade and risk vanishing at any time.
- **Rule:**
  - Posts published **before a configurable cutoff date** (e.g., `2015-01-01`) are hosted locally on `azblog` as clean readable Markdown mirrors (`ARCHIVED_MIRROR` rendering) with clear attribution and a link to the original/Wayback URL.
  - Posts published **on or after `2015-01-01`** on active/live blogs redirect out (`EXTERNAL_LINK`) to respect active creators' traffic.
  - Defunct/Wayback-only blogs remain locally mirrored regardless of publication date.

### Implementation Sketch
- Add a global default (`azblog.hosting.mirror-before-year: 2015`) plus optional per-blog override (`mirror_before_date` on `blogs`) in `sources.yaml`.
- Store `archived_bodies.body_markdown` for all pre-cutoff posts during ingestion (even when ingested via live RSS/Atom/WP API).
- Compute effective render mode per post (`effectiveHostingMode(post)`): render locally at `/posts/{id}` if `blog.hostingMode == ARCHIVED_MIRROR` OR (`post.publishedAt < cutoff` AND `archivedBody != null`); otherwise open `canonicalUrl` externally.
- Track a separate `activity_status` on `blogs` (`ACTIVE`, `DORMANT_LIVE`, `ARCHIVED_ONLY`) so "accessible URL" is clearly distinguished from "actively publishing".

---

## 2. Image Recovery & Long-Term Preservation — ✅ Implemented (Sprint 1 — local disk `/media/{sha256}.{ext}`; S3/R2 in Sprint 3)

### Idea
- Images add essential visual context, atmosphere, and historical value (especially for photo blogs like `ahmedphoto.wordpress.com` and older essays).
- Relying on hotlinking old Blogger/WordPress/Wayback image URLs leads to broken images over time.

### Implementation Sketch
- **Extraction:**
  - Keep meaningful content `<img>` tags (plus `<figcaption>` / `.wp-caption-text`) during HTML-to-Markdown conversion while filtering out tracking pixels (`stats.wordpress.com`, `botd.gif`), favicons, and `gravatar.com/blavatar`.
  - For Wayback Machine snapshots, resolve relative/dead image `src` attributes to raw Wayback asset URLs (`https://web.archive.org/web/{timestamp}im_/{original_img_url}`).
- **Preservation / Hosting:**
  - Create a `media_assets` table (`id`, `post_id`, `original_url`, `wayback_url`, `storage_key`, `content_type`, `sha256`, `width`, `height`, `status`).
  - Download images asynchronously with content-hash deduplication into durable storage (local disk volume in dev, S3 / Cloudflare R2 in production) and serve via `/media/{sha256}.{ext}` (rewriting image URLs in stored Markdown or at render time).
  - Graceful fallback: if an archival image returns 404 even on Wayback, omit it cleanly rather than rendering a broken image icon.

---

## 3. Combined Live + Wayback Ingestion (Historical Completeness & Diffing) — ✅ Implemented (Sprint 1; Wayback backfill verified on 12 Blogspot blogs; LiveJournal & diff flag in Sprint 4)

### Idea
- Manual inspection showed that some "live" blogs (e.g., `ilkinhajiyev.blogspot.com`) have **fewer** posts live today than existed in 2010–2012 Wayback snapshots (due to deleted posts, privacy toggles, or platform edits).
- Some domains were also hijacked/repurposed later (`mushvigmammadov.blogspot.com`, `monoloq.com`, `podkast.az`).

### Implementation Sketch
- Allow a `Blog` to configure a **secondary archival strategy** (e.g., `archive_fallback: true` / `wayback_backfill: true` alongside its primary `RSS` / `WORDPRESS_API` / `BLOGGER_ATOM` strategy).
- **Merge & Deduplication:**
  - Primary match: normalized `canonical_url` (handling `http`/`https`, `www.`, Blogger country-TLD redirects like `.blogspot.az` vs `.blogspot.com`, and trailing slashes).
  - Secondary match: same `blog_id` + normalized title + publish date (catches posts whose slug changed).
  - Keep live version as primary when identical; recover archive-only posts automatically with `wayback_url` provenance.
  - Optional future enhancement: store a `content_hash` / diff flag (`archive_differs_from_live`) when a post's archived text materially differs from the live version.
- **Real-world results (2026-12-15):** `archive_backfill: true` on small Blogspot blogs recovered deleted posts that no longer exist live (`Altay Göyüşov` +1 from 2011, `Arif Hacılı` +3 untitled 2010–2011 posts, `Erkin Qədirli` +1 from 2007, `Firudin Allahverdi` +2 from 2010); six other blogs matched Wayback exactly. Blogger navigation pages (`*_archive.html`, bare `/search`) are now excluded from CDX candidates. `Flying Carpets and Broken Pipelines` (653 posts), `Janice in Baku` and `Kənan Kərimzadə` have **not** been Wayback-checked yet. Wayback CDX is intermittently `503`/slow, so backfills may need a retry.
- **Hijacked / repurposed domains:** always probe a live blog's earliest/latest posts before ingesting. `arazbayram.blogspot.com` was taken over on 2015-10-01 by an unrelated English interior-design blog (2,139 posts) and must be ingested from Wayback with `wayback_to: "20150930"` instead.
- **Blogger short feeds:** some blogs (`Erkin Qədirli`, `Firudin Allahverdi`, `Kənan Kərimzadə`) publish only ~50-word summaries in `/feeds/posts/default`; `BloggerAtomIngestionStrategy` now fetches the full live article HTML whenever `content` is missing.
- **Additional Live Strategies Needed for the Backlog:**
  - `BloggerAtomIngestionStrategy` (`/feeds/posts/default?alt=json&max-results=150&start-index=1`) — Blogger natively exposes full historical posts via Atom/JSON feeds!
  - `LiveJournalStrategy` (Atom/RSS + archive pages for `ilgarmammadov.livejournal.com`).
  - WordPress.com public REST API (`https://public-api.wordpress.com/rest/v1.1/sites/{host}/posts/?number=100`) — works cleanly for `*.wordpress.com` blogs even when `/wp-json` isn't directly exposed!

---

## 4. Coherent Cross-Site Tagging & Search System — 🚧 Phase 1.5 Implemented (Sprint 2: Canonical Topics & PG Search; Sprint 4: `pgvector` Hybrid Search)

### Idea
- Raw tags across 75 blogs are inconsistent (mixed Azerbaijani/English/ASCII spelling, noisy one-off tags, or zero tags on older Blogger posts).
- Readers need coherent topic browsing and accurate Azerbaijani search across all sources.

### Implementation Sketch
- **Two-Layer Tagging:**
  1. Keep `raw_tags` as originally scraped for provenance.
  2. Introduce a controlled canonical taxonomy (`topics` table, e.g., `Siyasət`, `Tarix`, `Ədəbiyyat`, `İqtisadiyyat`, `Cəmiyyət`, `Mədəniyyət`, `Kino & Musiqi`, `Fəlsəfə`, `Təhsil`, `Media`, `Fərdi esse`, `Fotoqrafiya`) mapped via a `post_topics` join table.
  3. Populate canonical topics automatically via keyword/tag mapping rules + Phase 2 LLM/zero-shot classification (`bge-m3` cosine similarity against topic descriptions or local LLM tagging), editable in `/admin/triage`.
- **Hybrid Search (Phase 2):**
  - Combine `pgvector` semantic search (`bge-m3` embeddings handling Azerbaijani agglutinative suffixes) with PostgreSQL Full-Text / trigram (`pg_trgm`) + `ILIKE` keyword search and topic/author/date facets.

---

## 5. Unified Author Profiles (`/authors/{slug}`) — ✅ Implemented (Sprint 2)

### Idea
- Many authors wrote across multiple blogs and publications (e.g., Elçin İmanov on `yaram-az.blogspot.com` + `doktormann.wordpress.com`; Natiq Ədilov on `natig-adilov.blogspot.com` + `natiqadilov.com`; İlkin Hüseynli on `Rasional` + `BRI`).
- Readers should be able to click any author's name and see all of their writings across every platform in one clean editorial profile.

### Implementation Sketch
- Introduce an `authors` table:
  - `id`, `display_name`, `slug`, `aliases TEXT[]` (maps spelling/bilingual variants to one canonical author), `bio TEXT`, `avatar_url TEXT`, `external_links JSONB` (e.g., Facebook like Əhməd Muxtar's `https://www.facebook.com/profile.php?id=100063503772932`, Twitter/X, YouTube, personal sites), `private_contact_info JSONB` (admin-only outreach details — never exposed publicly).
- Add nullable `author_id BIGINT REFERENCES authors(id)` on `posts` (and/or `post_authors` for co-authored essays) and `default_author_id` on `blogs`.
- Public route `GET /authors/{slug}`: displays bio, curated social/profile links, source badges, and the author's combined timeline of posts across all blogs.

---

## 6. Author Contact Discovery & Outreach Tracker (Admin-Only) — ⏳ Planned (Sprint 3)

### Idea
- After ingesting blogs, collect publicly available contact info (email, Facebook, X/Twitter, LinkedIn, Telegram, About pages) so the curator can reach out to authors, inform them about `azblog`, verify attribution/bio details, and honor any preferences or opt-outs.
- Also extract complete author rosters from multi-author sites (`journaleast.wordpress.com`, `mediamazar.com`, `parketinq.com`) and identify anonymous/unknown blog owners (e.g., `kritikaparat.wordpress.com`) to discover additional blogs and channels.

### Implementation Sketch
- During ingestion (or a dedicated admin command), scan each blog's `/about`, `/contact`, `/elaqe`, sidebar links, and author bio blocks for `mailto:` and social profile URLs, storing them in an admin-only `author_outreach` / `authors.private_contact_info` store with outreach status (`NOT_CONTACTED`, `CONTACTED`, `APPROVED`, `OPT_OUT`).

---

## 7. Internal Cross-Post Link Preservation & Dead-Link Wayback Rescue — ✅ Implemented (Sprint 3)

### Idea
- **Preserve blogosphere interconnectedness:** Many Azerbaijani blog posts link directly to earlier posts on the same blog or to essays on other blogs in our archive. On `azblog`, those links currently point to original (often defunct) external URLs instead of keeping the reader inside the archive.
- **Prevent broken outbound links (link rot):** Older posts frequently contain many outbound links to external articles and sites that have since gone down — for example, `/posts/177` (*"Yayı olmayan il"* by Əli Novruzov) links to `https://azlogos.eu/yayi-olmayan-il/`. Clicking dead links degrades the reading experience and breaks historical references.
- **Resolution priority for every `<a href>` inside mirrored posts:**
  1. **Internal `azblog` match (highest priority):** If the target URL matches an ingested post in `posts` (via normalized `canonical_url` / `UrlNormalizer.dedupKey`, stripping Wayback prefixes like `https://web.archive.org/web/{ts}/...` first), rewrite the link to our internal route `/posts/{id}` (same-tab navigation, no `target="_blank"`) when that post is locally mirrored — preserving the living web of cross-references across our archive.
  2. **Live external URL:** If the link is external and still healthy (`HTTP 2xx/3xx` to a live non-parked page), keep the original URL opening in a new tab.
  3. **Dead external URL -> Wayback Machine rescue:** If the external URL is down (DNS failure, timeout, `404`/`410`/`5xx`, or known defunct domain), reconstruct it using a Wayback Machine snapshot closest to the post's `published_at` date (`https://web.archive.org/web/{timestamp}/{original_url}` via Wayback CDX/Availability API, or `https://web.archive.org/web/{yyyyMMdd}/{original_url}` fallback) and show a subtle archival indicator/title (e.g., *"Arxiv nüsxəsi (Wayback Machine)"*) while keeping the original URL visible in metadata/tooltip.

### Implementation Sketch
- **Database (`post_links` table, Flyway migration):**
  - `id`, `source_post_id BIGINT REFERENCES posts(id) ON DELETE CASCADE`, `original_url TEXT NOT NULL`, `normalized_url TEXT NOT NULL`, `target_post_id BIGINT REFERENCES posts(id) ON DELETE SET NULL`, `link_status TEXT` (`INTERNAL`, `LIVE`, `WAYBACK_RESCUED`, `DEAD_UNARCHIVED`, `UNCHECKED`), `http_status INT`, `wayback_url TEXT`, `checked_at TIMESTAMPTZ`.
  - Keep stored `archived_bodies.body_markdown` untouched as archival provenance; apply link rewrites dynamically in `MarkdownRendererService` (using the pre-resolved `post_links` map for the post) so re-ingesting new blogs automatically upgrades previously external links into internal `/posts/{id}` links without rewriting Markdown.
- **Internal Cross-Link Resolver (fast, offline, idempotent):**
  - Unwrap any existing `web.archive.org/web/{ts}/` prefix from `<a href>`, normalize via `UrlNormalizer.dedupKey(...)` (handling `http`/`https`, `www.`, `.blogspot.<ccTLD>`, trailing slashes, and `#fragment` anchors), and match against `posts.canonical_url` (and `blogs.base_url` -> `/?source={slug}` for blog-homepage links).
  - Run automatically on ingest, on startup/backfill, and whenever new sources are onboarded.
  - Bonus enabled by `post_links.target_post_id`: lightweight **"Bu yazıya istinad edənlər" (Backlinks / Cited by)** list on `/posts/{id}` to surface conversations across blogs.
- **Async Dead-Link Checker & Wayback Rescue Job (Admin-triggered / scheduled):**
  - Deduplicate unique external `normalized_url`s across `post_links`, probe them politely with bounded concurrency (`HEAD` with `GET` fallback + short timeout), and for failed URLs query Wayback CDX/Availability API (reusing `WaybackUrlResolver` patterns) for the nearest `200` capture around `source_post.published_at`.
  - Cache check results per normalized URL (with periodic re-check TTL, e.g., 30–90 days) so a dead domain is only queried once across all posts.
  - Expose an admin button/endpoint (`POST /admin/links/resolve` and `POST /admin/links/check-external`) in `/admin/triage` to re-run cross-link matching and Wayback dead-link rescue on demand.

---

### Implementation Status (2026-12-15)
- **Built:** Flyway `V7` `post_links`; `PostLinkService` (extract → match → render-time rewrite) and `ExternalLinkCheckService` (parallel HTTP probes, then polite sequential Wayback Availability/CDX rescue; rate-limited URLs stay `UNCHECKED`; manual redirect following with an SSRF guard on every hop so shortlinks such as `bit.ly` unwrap even when the destination host is dead). Admin buttons: `Daxili keçidləri yenilə` (`POST /admin/links/resolve`) and `Ölü keçidləri yoxla (Wayback)` (`POST /admin/links/check-external`).
- **Extras beyond the sketch:** `/tag/`, `/category/`, `/author/` links on ingested blogs route to `/?source={slug}&q={term}`; links whose redirect lands on an ingested post become `INTERNAL`; `bit.ly` targets are rescued via Wayback; bot-wall status codes (`403`, `429`, LinkedIn `999`) count as live, only DNS failures/`404`/`410`/`5xx` count as dead.
- **First audit (5-blog stage, 1,501 links / 1,016 distinct URLs):** `1,126` live, `171` internal, `165` Wayback-rescued, `39` dead/unarchived → **97.4%** resolve to a working destination (e.g. `/posts/177` now links to the Wayback copy of `azlogos.eu/yayi-olmayan-il/`).
- **Decision (curator feedback):** link resolution is **on demand**, not run automatically after every ingest; the curator reviews posts daily and fixes issues as they appear. The 12 blogs added since the audit have not been re-resolved or re-checked yet.
- **Bug fixed along the way (`V8`):** `UrlNormalizer` re-encoded `%` on every call (`%C9%99` → `%25C9%2599`), corrupting 31 canonical URLs and blocking link matching.
- **Scaling note:** both operations are synchronous admin requests; move them to background jobs with progress once the archive passes ~2,000 mirrored posts.

---
## 8. Mobile-First Reading & Discovery Experience — ✅ Implemented (Sprint 3; CSS + header toggle, needs real-device QA)

### Idea
- Most Azerbaijani readers will discover and open `azblog` links from Telegram, Facebook, and X on their phones, so the public catalog and archival reader must feel like a polished mobile reading app rather than a shrunk desktop layout.

### Implementation Sketch
- **Responsive navigation & search:** Compact sticky/collapsible mobile header with accessible menu toggle and full-width search bar on small viewports (`< 768px`).
- **Editorial reader (`/posts/{id}`):** Comfortable mobile line length, font size (`17px`–`18px`), generous line-height, full-bleed/edge-aligned responsive images, horizontal scroll wrappers for wide Markdown tables/code blocks (preventing page-level horizontal overflow), and compact provenance banners.
- **Feed & discovery (`/`, `/authors`, `/authors/{slug}`):** Single-column post cards on narrow screens, touch-friendly (`>= 44px`) tap targets, horizontally scrollable topic/source filter pills, and clean mobile pagination controls.
- **Admin triage (`/admin/triage`):** Stacked card actions so quick curation on a phone is also usable.

---

## 9. Optional Reader Accounts: Mark as Read, Likes & Synced Library — ⏳ Planned (Sprint 4 / Phase 2; bookmarks specified in §12)

### Idea
- Keep the core reading, browsing, search, and `localStorage` recommendations completely **zero-signup** so casual visitors have zero friction.
- Offer **optional reader sign-up** for returning readers who want to track their reading across devices:
  - **Mark posts as read** (explicit toggle + optional auto-mark on open, with a subtle visual indicator on feed cards and a "Hide read" filter).
  - **Like / appreciate posts** (and optionally **bookmark / save for later**), surfacing a personal reading history & liked-posts shelf.
  - Feed likes and read history into the personalized **"Sizin üçün" (For You)** recommendation engine (weighting liked posts higher than passively read ones).

### Implementation Sketch
- **Auth:** Lightweight passwordless magic-link email login or standard email/password (or OAuth) via Spring Security, completely separate from the `ROLE_ADMIN` curator role.
- **Database (Flyway migration):**
  - `users` (`id`, `email UNIQUE`, `display_name`, `password_hash`, `role` [`READER` / `ADMIN`], `created_at`).
  - `user_post_interactions` (`user_id REFERENCES users(id)`, `post_id REFERENCES posts(id)`, `is_read BOOLEAN`, `read_at TIMESTAMPTZ`, `is_liked BOOLEAN`, `liked_at TIMESTAMPTZ`, `is_bookmarked BOOLEAN`, `PRIMARY KEY (user_id, post_id)`).
- **Zero-to-account migration:** When a visitor signs up, optionally import their existing `localStorage` `read_history` into `user_post_interactions` so nothing is lost.
- **UI & Endpoints:** Lightweight toggle buttons (`Oxundu` / `Bəyən`) on post cards and `/posts/{id}`, plus a personal `/me` (or `/library`) view for read/liked/saved posts.

---

## 10. Admin Tag & Topic Editing on Published Posts — 🚧 Partially Implemented (Canonical topics in `/admin/triage`; full inline & raw-tag editing planned in Sprint 3)

### Idea
- Even after a post is published (or auto-published), curators frequently spot missing, misclassified, or noisy tags while reading the live site and need a fast way to fix them without re-ingesting.
- **Current state:** Canonical topics can already be changed on published posts via `/admin/triage?status=PUBLISHED` (*"Dərc edilənlər"* → *"Mövzuları redaktə et"*, saved as `MANUAL` overrides).
- **Planned enhancements:**
  - **Direct inline editing on `/posts/{id}` (admin-only):** When signed in as an admin, show a discreet *"Mövzu və teqləri redaktə et"* control right on the published post page (and/or card) so the curator can update canonical topics and raw tags in place without hunting through `/admin/triage`.
  - **Raw `posts.tags` editing:** Allow adding, renaming, or removing individual scraped `posts.tags` entries (e.g., removing noisy tags like `"Bütün yazılar"` or fixing typos) in addition to canonical `topics`.
  - **Searchable `/admin/triage`:** Add a title/keyword search filter to `/admin/triage` (especially useful under *Dərc edilənlər* / *Seçilmişlər* once there are hundreds or thousands of published posts) and optional bulk topic/tag editing.

### Implementation Sketch
- Add `POST /admin/posts/{id}/tags` (updating `posts.tags` and/or canonical `post_topics` with `MANUAL` source, redirecting back to `returnUrl` such as `/posts/{id}` or `/admin/triage`).
- Conditionally render the inline admin edit drawer on `post/reader.html` only when authenticated with `ROLE_ADMIN` (once Spring Security is enabled in Sprint 3).
- Add a `?q=` search parameter to `GET /admin/triage` so curators can immediately pull up any published post to adjust its tags, topics, or curation status.

---

## 11. Two-Pass Feed Ranking (Volume-Skew & Archive-Timestamp Fix) — ✅ Implemented

### Problem
- Chronological order breaks on a mixed aggregator: prolific publishers (BRI, `Flying Carpets and Broken Pipelines` at 653 posts) flood the page, and a 2011 Wayback essay always loses to a 2026 post sorted by `published_at`.

### What was built
- **Pass 1 — `BaseScore`:** editorial weight (`FEATURED` 1.0 / `PUBLISHED` 0.5) + freshness against `curated_at` (Flyway `V6`, stamped when a post becomes public) using `1/(1+days)^0.8` + deterministic daily jitter in `[0, 0.35]` seeded by `(postId, today in Asia/Baku)` so evergreen posts rotate daily while `?page=2` stays stable.
- **Pass 2 — greedy diversity re-rank (`FeedRankingService`):** `EffectiveScore = BaseScore × 0.55^seenPerBlog`, adjacency penalty (×0.25 previous card, ×0.6 two cards back) and a mild active/archive weave (×0.85 per same hosting mode in the last 3 picks).
- Applied to the default browse feed only (search results and source/author-scoped feeds keep their own ordering); candidate pool capped at `1,500` rows.
- **Future:** replace `baseScore()` with `cosineSimilarity(userProfile, postEmbedding)` for "Sizin üçün" and keep Pass 2 untouched. Raise the pool cap or pre-rank in SQL beyond ~1,500 public posts.

---

## 12. Save for Later / Bookmarks (`Sonra oxu`) — ⏳ Planned (Phase A: Sprint 3 zero-signup; Phase B: Sprint 4 synced)

### Idea
- Readers should be able to **save posts to read later** and **bookmark blogs/authors they like**, without being forced to sign up.
- Many readers discover `azblog` from Telegram/Facebook/X on a phone, skim, and want to come back to an essay later; mirrored essays are long reads.

### Phase A — Zero-signup bookmarks (`localStorage`)
- **Save a post:** bookmark toggle (`Sonra oxu` / `Saxlanıb`) on every feed card and on `/posts/{id}`; works for both mirrored posts and external-link posts (saved item stores `postId` only, resolves title/blog/URL from the server).
- **Save a blog or author:** `İzlə` / `Saxla` button on source pages (`/?source={slug}`) and `/authors/{slug}`; the saved shelf shows their newest posts.
- **`/saved` page:** two tabs — *Saxlanmış yazılar* (newest saved first, with `Oxundu` / remove actions, estimated reading time from `word_count`) and *Saxlanmış bloqlar və müəlliflər*; empty-state prompts explain the feature.
- **Header indicator:** small saved-count badge next to search; mobile-friendly (44px targets).
- **Portability:** `Export` / `Import` (JSON file or copy-paste string) so readers can move saves between devices before accounts exist; versioned `localStorage` key (`azblog.library.v1`).
- **Server support:** `GET /api/posts?ids=1,2,3` (public, minimal DTO: id, title, blog, author, date, hosting mode, canonical URL) used by `/saved`; no personal data is stored server-side.
- **Recommendations:** saved posts count as a stronger signal than passive reads in the future "Sizin üçün" feed.

### Phase B — Synced library (with optional accounts, §9)
- `user_post_interactions.is_bookmarked` (already sketched in §9) plus `user_followed_sources` / `user_followed_authors`.
- On sign-up, offer to import the existing `localStorage` library so nothing is lost; the `/library` view shows *Saved*, *Liked* and *Read* shelves.
- Optional: weekly digest of new posts from followed blogs/authors (reuses the newsletter infrastructure).

### Implementation Sketch
- Phase A is frontend-only plus one read-only endpoint; no migration needed. Add a small vanilla-JS module (`library.js`) used by `fragments/post-card.html`, `post/reader.html`, source and author pages.
- Phase B: Flyway migration for `user_followed_sources(user_id, blog_id, created_at)` and `user_followed_authors(user_id, author_id, created_at)`, endpoints `PUT/DELETE /api/me/bookmarks/{postId}` and `/api/me/follows/...`.

---

## 13. Source Onboarding Playbook (Learned from the First 17 Sources) — ✅ Documented

1. **Probe first:** call `/feeds/posts/default?alt=json` for totals, earliest/latest dates and author; check for hijacked domains (`arazbayram.blogspot.com`) and short feeds (full-page fallback exists).
2. **Take canonical author names from `SOURCES_BACKLOG.md`** (not from feed metadata) and add aliases for transliterations/blog names in `authors.yaml` (`Ülvi Həsənli`, `Arzu Qeybulla`, `Cavanşir Ağamalıyev`).
3. **Seed** via `sources.yaml` (restart seeds new blogs), ingest with `POST /admin/ingest/{id}?all=true`, mark `⏳ Wayback snapshots not checked yet` in `SOURCES_BACKLOG.md`.
4. **Wayback backfill** (`archive_backfill: true`) for small blogs; skip very large ones until needed; retry on Archive.org `503`s.
5. **Verify:** per-blog post/mirrored/media counts, public routes return `200`, then update `SOURCES_BACKLOG.md` and `ROADMAP.md`.

---

## 14. Embedded Video Preservation (YouTube, Vimeo & Legacy Blog Embeds) — ⏳ Planned (Sprint 3 / 4)

### Idea
- Many live-ingested and archived Azerbaijani blog posts—especially on older Blogspot blogs such as `hipermilli.blogspot.com` (Ülvi Həsənli)—rely on embedded YouTube videos (or Vimeo / SoundCloud / Dailymotion / legacy `<object>` Flash YouTube embeds) as the centerpiece of the post.
- Currently, HTML-to-Markdown extraction and `MarkdownRendererService`'s strict `Jsoup` safelist strip `<iframe>`, `<object>`, and `<embed>` tags, leaving video-centric posts looking empty or missing key context (and often causing them to be flagged as low-word-count in triage).
- We want to safely preserve and render supported video embeds inside the local reader (`/posts/{id}`) without opening arbitrary XSS vectors or bloating page loads.

### Implementation Sketch
- **Extraction (`ContentExtractor`):**
  - Before converting post HTML to Markdown, detect video embeds across modern and legacy markup:
    - `<iframe src="...">` (`youtube.com/embed/{id}`, `youtube-nocookie.com/embed/{id}`, `youtu.be/{id}`, `player.vimeo.com/video/{id}`, `dailymotion.com/embed/video/{id}`).
    - Legacy 2007–2013 Blogger/WordPress `<object>` / `<embed>` Flash players (`youtube.com/v/{id}`, `youtube.googleapis.com/v/{id}`, plus Wayback-wrapped `web.archive.org/web/{ts}/http://www.youtube.com/v/{id}` URLs).
    - Standalone YouTube/Vimeo watch URLs placed on their own paragraph (WordPress oEmbed style).
  - Replace each recognized embed with a clean, portable Markdown placeholder/link format (e.g., a standalone fenced directive or normalized canonical watch URL such as `[YouTube video](https://www.youtube.com/watch?v={id})` or `::video[youtube]({id})`) so stored `archived_bodies.body_markdown` stays plain, safe Markdown rather than raw HTML.
- **Safe Rendering (`MarkdownRendererService`):**
  - Never allow arbitrary `<iframe>` tags through `READER_SAFELIST`. Instead, keep `Jsoup.clean(...)` strict, then post-process only allowlisted video placeholders/IDs into a responsive 16:9 wrapper (`<figure class="reader-video">`) with privacy-friendly embeds (`https://www.youtube-nocookie.com/embed/{id}`, `loading="lazy"`, `referrerpolicy="strict-origin-when-cross-origin"`, `allowfullscreen`) — or a lightweight click-to-load thumbnail facade (`i.ytimg.com/vi/{id}/hqdefault.jpg` + play button) that only loads the iframe on click for fast mobile performance.
  - Include a small fallback caption/link underneath (e.g., *"YouTube-da aç ↗"*) in case a video has embedding disabled or was removed.
- **Triage & Backfill:**
  - Factor detected video embeds into `NoteworthyEvaluator` so short commentary posts built around a video aren't misjudged as empty stubs.
  - Add a targeted re-extract/backfill pass (reusing existing re-extraction tooling) for already-ingested blogs known to contain embeds (starting with `hipermilli.blogspot.com`, `rasional.org`, etc.).

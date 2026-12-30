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
  - **Mark posts as read (`Oxundu`):** explicit toggle + optional auto-mark on open, hiding marked posts from the user's main feed (see §15 for zero-signup + synced behavior).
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
- Optional: weekly digest of new posts from followed blogs/authors (reuses the newsletter infrastructure in §16).
- **Folders / Collections:** organize saved items into custom bookmark folders (see §17).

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

## 14. Embedded Video Preservation (YouTube, Vimeo & Legacy Blog Embeds) — ✅ Implemented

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

---

## 15. "Oxundu" (Mark as Read) & Auto-Hide from Main Feed — ⏳ Planned

### Idea
- Readers browsing a large multi-blog feed quickly encounter posts they have already read.
- Users should be able to mark any post as **`Oxundu`** directly from feed cards or the reader page (`/posts/{id}`), and **automatically remove/hide those marked posts from their main feed** so only unread/fresh writing remains visible.
- Works **zero-signup** out of the box via `localStorage`, and syncs across devices once optional reader accounts (§9) are enabled.

### Implementation Sketch
- **Zero-signup (`localStorage`):**
  - Store read post IDs (`readIds` with timestamps) in the versioned client store (`azblog.library.v1`, alongside §12 bookmarks).
  - Add a lightweight `Oxundu` toggle button on every feed card (`fragments/post-card.html`) and on `/posts/{id}` (plus optional "mark as read on open" preference).
  - When a post is marked `Oxundu`, smoothly remove/hide it from the main feed (`/`), show a brief undo toast (*"Oxundu kimi işarələndi — Geri al"*), and adjust pagination/refill (or fetch the next candidate batch from a lightweight feed JSON endpoint so pages don't look sparse after hiding many items).
  - Provide a subtle feed filter toggle (*"Oxunmuşları göstər"*) and a dedicated read-history tab in `/saved` (or `/library`) so users can revisit or unmark posts anytime.
- **Synced accounts (extends §9):**
  - Persist `is_read` / `read_at` in `user_post_interactions` and exclude `is_read = TRUE` server-side in the main feed query when the user is signed in (unless `?showRead=true` is passed).
  - On sign-up/login, merge existing `localStorage` `readIds` into `user_post_interactions`.

---

## 16. Email Newsletter & Curated Digests — ⏳ Planned (Sprint 4)

### Idea
- Many readers prefer receiving a periodic curated email digest (e.g., weekly top archived essays and newly published posts from active Azerbaijani blogs) rather than checking the feed manually.
- Collect subscriber emails cleanly with double opt-in and one-click unsubscribe, and later support optional digests scoped to followed blogs/authors (§12 Phase B).

### Implementation Sketch
- **Subscription & Verification:**
  - Minimalist email capture form (`POST /api/subscribe`) in the feed/footer/reader view.
  - Flyway migration for `subscribers` (`id`, `email UNIQUE`, `status` [`PENDING`, `ACTIVE`, `UNSUBSCRIBED`], `confirm_token`, `unsubscribe_token`, `frequency` [`WEEKLY`, `MONTHLY`], `created_at`, `confirmed_at`).
  - Send a lightweight confirmation link (double opt-in) via SMTP / transactional email API (e.g., Resend, Postmark, or SES) with an instant one-click unsubscribe URL on every email.
- **Digest Generation & Sending:**
  - Scheduled job (or admin-triggered send from `/admin/newsletter`) assembling a clean HTML + plain-text digest from recent `FEATURED` / high-scoring posts and newly onboarded archives.
  - Track `newsletter_issues` / `last_sent_post_ids` so posts are never duplicated across consecutive digests.

---

## 17. Bookmark Folders & Collections (`Sonra oxu` Qovluqları) — ⏳ Planned (Extends §12)

### Idea
- As readers save dozens of essays, a single flat `Sonra oxu` list becomes hard to navigate.
- Allow users to create custom **bookmark folders** (e.g., *"Tarix"*, *"Həftəsonu oxu"*, *"İqtisadiyyat araşdırmaları"*) to organize saved posts by topic, mood, or project.

### Implementation Sketch
- **Phase A — Zero-signup (`localStorage`):**
  - Extend `azblog.library.v1` (§12) with `folders: [{ id, name, createdAt }]` and `folderIds: string[]` per saved post (defaulting to an *"Ümumi"* / uncategorized view).
  - On `/saved`, add a folder sidebar/pill bar with **Create**, **Rename**, and **Delete** folder actions (deleting a folder keeps the saved posts in *"Bütün saxlanılanlar"*).
  - When clicking the bookmark button on a card or `/posts/{id}`, save immediately with one tap and offer an optional quick-assign popover to pick or create a folder.
  - Include folders in the JSON `Export` / `Import` portability payload.
- **Phase B — Synced library (§9 & §12 Phase B):**
  - Flyway migration for `bookmark_folders (id, user_id, name, position, created_at)` and `bookmark_folder_items (folder_id, post_id, added_at, PRIMARY KEY (folder_id, post_id))`.
  - Endpoints `GET/POST /api/me/folders`, `PATCH/DELETE /api/me/folders/{id}`, and `PUT/DELETE /api/me/folders/{id}/posts/{postId}`.

---

## 18. Reader Feedback Section (Header / Footer → Email) — ⏳ Planned

### Idea
- Give visitors an immediate, zero-friction way to contact the maintainer from anywhere on the site (e.g., reporting a broken post/link, suggesting an Azerbaijani blog to archive, flagging a formatting/encoding bug, or sharing general feedback) without needing to hunt for an email address.

### Implementation Sketch
- **UI Placement:**
  - Add a discreet *"Rəy bildir"* (Feedback) trigger in the site **footer** (and/or compact **header** / mobile menu) that opens a lightweight modal or expandable drawer.
  - Fields: category (`Yeni bloq təklifi`, `Xəta / ölü keçid`, `Təklif / Ümumi rəy`), message textarea, optional reply email/name, and hidden page context (`pageUrl`, `postId` if opened on `/posts/{id}`).
- **Backend & Email Delivery:**
  - Endpoint `POST /api/feedback` with basic server-side validation, IP rate-limiting, and an invisible honeypot field (avoiding annoying CAPTCHAs).
  - Forward submissions directly to the maintainer's configured inbox (`azblog.feedback.recipient-email`) via Spring Mail / SMTP (or transactional email provider), setting `Reply-To` when the reader provided an email.
  - Optionally persist submissions in a `feedback_messages` table as a durable audit/fallback in case mail delivery temporarily fails.

---

## 19. "Star on GitHub" CTA (Header / Footer) — ⏳ Planned

### Idea
- Highlight that `azblog` is an open-source preservation project and invite developers, archivists, and readers to star the repository, follow progress, or contribute source lists/parsers.

### Implementation Sketch
- Add a clean **"Star on GitHub"** button/badge in the **footer** (and optionally a compact icon/link in the desktop **header** and mobile drawer), pointing to the configured GitHub repository URL (`azblog.site.github-url`, opened with `target="_blank" rel="noopener noreferrer"`).
- Keep the badge lightweight (inline SVG GitHub + star icon; optional cached star count fetched asynchronously/server-side with a short TTL so page rendering never blocks on the GitHub API).

---

## 20. Creator Attribution ("Created by ...") & Other Projects (Footer) — ⏳ Planned

### Idea
- Give visitors context on who maintains `azblog`, provide direct personal links (`[my links]`), and showcase other projects built by the creator.

### Implementation Sketch
- Add a compact attribution block in the global **footer** (`fragments/footer.html`):
  - **"Created by [Name / Handle]"** with configurable personal links (e.g., GitHub, LinkedIn, X/Twitter, personal website/blog — driven by `azblog.creator.*` properties or footer config so `[my links]` are easy to update).
  - **"Other Projects"** row or compact list alongside/below the attribution (configurable list of `{ name, description, url }` items) to cross-link other tools, open-source repos, or writing projects by the creator without cluttering the reading layout.

---

## 21. More Frequent Feed Re-Ranking / Refresh Interval — ⏳ Planned (Extends §11)

### Idea
- Currently, `FeedRankingService` (§11) seeds its deterministic jitter with `(postId, today in Asia/Baku)`, meaning the main feed only shuffles/rotates **once every 24 hours**.
- Returning visitors who check `azblog` multiple times a day see the exact same front page all day long.
- **Goal:** Re-rank / refresh the main feed more frequently—e.g., every **~5 hours** (exact cadence TBD; configurable so it can be tuned easily)—while keeping pagination (`?page=2`, `?page=3`, …) stable within each active time bucket.

### Implementation Sketch
- Replace the daily date seed (`LocalDate` in `Asia/Baku`) with a configurable **time-bucket seed** (`azblog.feed.rerank-interval-hours`, e.g., `5` or `4`–`6` hours TBD): `epochSeconds / (intervalHours * 3600)` (or aligned to `Asia/Baku` day-buckets).
- Keep the deterministic hash over `(postId, bucketIndex)` so every page of a multi-page browse session remains consistent within the same window, while surfacing a fresh mix of evergreen and archived essays several times a day.

---

## 22. General Dark Mode for the Website — ✅ Implemented

### Idea
- Offer a site-wide **dark mode** across all public pages (feed, reader, authors, sources, saved shelf, search) for comfortable low-light and nighttime reading.
- Respect the user's system preference (`prefers-color-scheme: dark`) by default, with a manual toggle (light / dark / system) persisted in `localStorage`.

### Implementation Sketch
- Define semantic CSS custom properties (surfaces, text, muted text, borders, accents, code blocks, provenance banners) for both light and dark palettes, applied via a `data-theme` attribute on `<html>` (with a tiny inline head script to prevent flash of wrong theme on load).
- Add a compact theme toggle button in the site header / mobile menu (and optionally in the reader toolbar), ensuring sufficient contrast across cards, topic pills, Markdown tables, blockquotes, and embedded media frames.

---

## 23. Pin Mobile Topic Scroller to the Selected Topic — ✅ Implemented (Extends §8)

### Idea
- On mobile, after selecting a topic from the horizontal topic filter scroller, the scroller currently resets back to the start of the list instead of showing the active topic in view.
- Keep/pin the horizontal topic scroller to the **selected topic** after selection/navigation so the user can immediately see which topic is active without scrolling back to find it.

### Implementation Sketch
- On page load (and/or when the active topic chip changes), locate the active topic pill inside the horizontal topic scroller and scroll it into view (`scrollIntoView({ inline: 'center', block: 'nearest' })` or direct `scrollLeft` calculation) — optionally keeping it visually centered or near the leading edge with comfortable padding, while avoiding jarring vertical page jumps.

---

## 24. Active Cultural Spaces & Events Directory (`Teatrlar`, `Tamaşalar`, `Kino nümayişləri`, etc.) — ⏳ Planned

### Idea
- Extend `azblog` beyond written essays with a dedicated section highlighting active Azerbaijani cultural spaces and events—such as **`Teatrlar`** (theaters), **`Tamaşalar`** (plays/performances), **`Kino nümayişləri`** (film screenings), exhibitions, book talks, and community gatherings.
- Give readers a single curated place to discover living cultural spaces and upcoming programs alongside essays, reviews, and archival writing on those same venues and events.

### Implementation Sketch
- **Data Model (Flyway migration):**
  - `cultural_spaces` (`id`, `name`, `slug`, `category` [`THEATER`, `CINEMA`, `GALLERY`, `BOOKSHOP`, `CULTURAL_CENTER`, `OTHER`], `city`, `address`, `description`, `website_url`, `social_links JSONB`, `is_active BOOLEAN`, `created_at`, `updated_at`).
  - `cultural_events` (`id`, `space_id REFERENCES cultural_spaces(id)`, `title`, `category` [`PLAY`, `SCREENING`, `EXHIBITION`, `TALK`, `CONCERT`, `OTHER`], `description`, `starts_at TIMESTAMPTZ`, `ends_at TIMESTAMPTZ`, `ticket_url`, `source_url`, `status` [`UPCOMING`, `PAST`, `CANCELLED`]).
- **Public Routes & Discovery:**
  - Dedicated `/culture` (or `/mədəniyyət` / `/spaces`) directory with category filter pills (`Teatrlar`, `Tamaşalar`, `Kino nümayişləri`, etc.), active spaces list, and an upcoming-events view.
  - Cross-link related essays/reviews from `posts` (via topics/tags or optional `space_id` / `event_id` references) so readers can move seamlessly between events and critical writing.
- **Curation & Admin:**
  - Lightweight CRUD form in `/admin` (plus optional periodic import from official venue pages/feeds or reader submissions via §18 feedback).

---

## 25. MCP Server for Research, Search & Agent Integration — ⏳ Planned

### Idea
- Expose a **Model Context Protocol (MCP)** server for `azblog` so external sites, AI assistants, and research agents can directly search, browse, and pull structured context from the archive without brittle HTML scraping.
- Make cross-archive research, citation lookup, author bibliography discovery, and topic exploration effortless for external tools and workflows.

### Implementation Sketch
- **Read-Only Public Tool Surface:**
  - `search_posts` (keyword/hybrid query with `topic`, `author`, `source`, `date_from`, `date_to`, `hosting_mode`, and pagination filters).
  - `get_post` (metadata, canonical/Wayback URL, effective hosting mode, citations/backlinks, and mirrored Markdown body when available; metadata + canonical link only for `EXTERNAL_LINK` posts).
  - `list_authors` / `get_author` (unified author profile, aliases, bio, and bibliography across all blogs).
  - `list_sources` (ingested blogs/publications with activity status, hosting mode, and post counts).
  - `list_topics` (canonical taxonomy with post counts).
  - Optional: `get_backlinks` (posts citing a given post via `post_links`).
- **Transport & Packaging:**
  - Expose a remote Streamable HTTP / SSE MCP endpoint backed directly by `azblog`'s read-only service/API layer (or a lightweight companion MCP package wrapping the public `/api/*` JSON endpoints) with zero auth required for public read-only search.
  - Add sensible rate limiting, bounded page sizes, and clear attribution metadata (`azblog` URL, original `canonical_url`, `wayback_url`, author) in every tool response.

---

## 26. Rebalance `FEATURED` Post Ranking in the Main Feed — ⏳ Planned (Extends §11)

### Idea
- Currently, `FeedRankingService` (§11) assigns `FEATURED` posts double the editorial weight of `PUBLISHED` posts (`1.0` vs `0.5`), causing featured posts to crowd the top of the main feed and reappear too frequently.
- Adjust the ranking algorithm so `FEATURED` posts get a softer boost (or controlled placement/decay) and regular `PUBLISHED` essays remain prominent across the main feed.

### Implementation Sketch
- Lower and externalize the `FEATURED` vs `PUBLISHED` editorial weights (e.g., `azblog.feed.featured-weight` vs `published-weight`) instead of hardcoding `1.0` / `0.5`, narrowing the gap so strong/fresh/jittered `PUBLISHED` posts regularly outrank older `FEATURED` ones.
- Consider adding a **featured boost decay** (stronger boost shortly after `curated_at`, tapering off over time) and/or a **featured-spacing/cap penalty** in Pass 2 (e.g., capping how many `FEATURED` posts can appear in the first page or applying a streak penalty when featured posts are picked back-to-back).
- Combine cleanly with §21's shorter time-bucket re-rank interval so featured posts rotate naturally instead of sticking to the top.

---

## 27. Book Recommendations Directory (`Kitab tövsiyələri`) — ⏳ Planned

### Idea
- Surface all books recommended or reviewed across ingested Azerbaijani blogs in one dedicated **`Kitab tövsiyələri`** section.
- For each book, show key details (title, book author, cover/note) alongside direct links to the **original post(s)** where it was recommended and to the **recommender's author profile** (`/authors/{slug}`).

### Implementation Sketch
- **Data Model (Flyway migration):**
  - `books` (`id`, `title`, `author_name`, `slug`, `language`, `year`, `cover_url`, `external_url` [e.g., Goodreads/publisher], `created_at`).
  - `book_recommendations` (`id`, `book_id REFERENCES books(id)`, `post_id REFERENCES posts(id)`, `recommender_author_id REFERENCES authors(id)`, `excerpt TEXT`, `rating` nullable, `created_at`) so the same book recommended by multiple bloggers aggregates cleanly under one entry.
- **Public Route & Discovery:**
  - Dedicated `/books` (or `/kitablar`) page listing recommended books (searchable/filterable by genre, language, book author, or recommender), showing how many posts/authors mention each book, with links to `/posts/{id}` (or external canonical URL) and `/authors/{slug}`.
  - Cross-link a compact *"Tövsiyə olunan kitablar"* badge/box on `/posts/{id}` and on `/authors/{slug}` when recommendations exist.
- **Curation & Extraction:**
  - Manual add/edit in `/admin` (including flagging books directly from `/admin/triage` or `/posts/{id}`).
  - Optional future pass: assist discovery by scanning posts tagged with `Ədəbiyyat` / `Kitab` / `kitab tövsiyəsi` (or using an LLM extraction queue for curator approval).

---

## 28. Cohesive Editorial Icon System (Replace Generic Glyphs & Ad-Hoc Icons) — ⏳ Planned

### Idea
- The UI currently mixes raw Unicode glyphs (`←`, `→`, `↗`, `▾`, `×`, `⧖`, play triangles) with ad-hoc inline SVGs of differing stroke weights (bookmark, theme toggle) and CSS bars (mobile menu toggle). Raw Unicode arrows in particular render inconsistently across OS fonts and look cheap next to `Inter` and `Source Serif 4`.
- Reimplement the entire site's icon set using one visually cohesive, editorial-grade SVG icon language—either adopting a refined single-family set (e.g., Phosphor Light/Regular, Lucide, Tabler, or Radix Icons) or designing a small custom bespoke SVG set tailored to `azblog`'s sharp borders and typography.

### Implementation Sketch
- **Audit & Inventory:** Replace all raw text glyphs and mismatched SVGs across templates and JS (`fragments/layout.html`, `fragments/post-card.html`, `feed/index.html`, `post/reader.html`, `authors/profile.html`, `admin/triage.html`, `admin/login.html`, `static/js/bookmarks.js`, and CSS pseudo-elements like `.link-wayback::after`):
  - Directional & navigation arrows (`arrow-left`, `arrow-right`, `arrow-up-right` for external links, `chevron-down` for dropdowns/accordions).
  - UI controls (bookmark outline/filled, theme icons, search, close/clear `×`, mobile menu/close, video play button, Wayback/archive indicator).
- **Unified Visual Grammar:** Standardize viewBox (`16×16` or `24×24`), optical alignment (`vertical-align` / flex centering), consistent stroke width (e.g., `1.5px` matching `Inter` medium/regular weight), sharp or subtly editorial linecaps/joins, and `currentColor` inheritance so every icon looks sharp in both light and dark modes.
- **Zero-Bloat Delivery (CSP-Safe):** Serve icons via a single static SVG sprite (`/icons/sprite.svg` with `<svg><use href="..."/></svg>`) or a shared Thymeleaf fragment (`fragments/icons.html`) so icons stay zero-dependency, cacheable, crisp on HiDPI screens, and easy to reuse across server-rendered HTML and client-side JS cards.

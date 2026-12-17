# `azblog` Engineering & Architecture Improvements

> **Purpose:** Tracks security hardening, reliability, scalability, testing, and code-structure improvements separate from product features in [FEATURE_IDEAS.md](./FEATURE_IDEAS.md) and sprint milestones in [ROADMAP.md](./ROADMAP.md).
>
> **Companion docs:**
> - [ROADMAP.md](./ROADMAP.md) — sprint milestones & build status
> - [FEATURE_IDEAS.md](./FEATURE_IDEAS.md) — product features & editorial design
> - [DEPLOY.md](./DEPLOY.md) — production Docker & backup operations

---

## Priority Overview

| Priority | Theme | Target Items |
| :--- | :--- | :--- |
| **P0** | Security & Production Stability | Outbound SSRF/OOM guard, rate-limit & proxy trust fixes, URL scheme validation, async admin jobs, search & startup DB safety |
| **P1** | Concurrency, Caching & Testing | Thread-pool/locking fixes, atomic ingest transactions, homepage/topic caching, Testcontainers + CI |
| **P2** | Architecture & Maintainability | `@ControllerAdvice` & validation, View DTOs, N+1 batch fixes, `ContentExtractor` split, `pom.xml` & dead-query cleanup |
| **P3** | Defense-in-Depth, SEO & Ops Polish | Strict `script-src` CSP, `/sitemap.xml` & `/feed.xml`, structured logging, media CDN, immutable properties & probes |

---

## P0 — Security & Production Stability

### 1. Outbound SSRF Guard & Bounded Stream Reads in `IngestionHttpClient`
- **Status:** ✅ Done
- **Where:** `security/OutboundUrlGuard.java`, `ingestion/IngestionHttpClient.java` (`fetchBytes`, `fetchUtf8`), `media/MediaPreservationService.java`, `link/ExternalLinkCheckService.java`
- **Issue:** `IngestionHttpClient` uses `Redirect.NORMAL` with no SSRF protection, allowing scraped/hijacked blogs to point images or redirects at internal services (`127.0.0.1`, Docker `postgres:5432`, cloud metadata `169.254.169.254`). Furthermore, `fetchBytes` buffers the entire payload via `BodyHandlers.ofByteArray()` *before* checking `maxBytes`, and `fetchUtf8` has no size cap—risking JVM OOM crashes (`-XX:+ExitOnOutOfMemoryError`).
- **Action items:**
  - [x] Extract a shared `OutboundUrlGuard` (blocking IPv4 loopback/private/link-local/CGNAT `100.64.0.0/10` + IPv6 ULA `fc00::/7` & mapped addresses) used by both `IngestionHttpClient` and `ExternalLinkCheckService`.
  - [x] Switch `IngestionHttpClient` to `Redirect.NEVER` with manual per-hop SSRF validation (max 5 hops).
  - [x] Read responses via `BodyHandlers.ofInputStream()` with a bounded byte reader enforcing hard caps on both `fetchBytes` and `fetchUtf8`.

### 2. Rate-Limit Hardening & Proxy Header Trust
- **Status:** ✅ Done
- **Where:** `application.yml`, `docker-compose.prod.yml`, `deploy/Caddyfile`, `security/RateLimitFilter.java`, `security/SecurityConfig.java`
- **Issue:**
  1. `server.forward-headers-strategy: framework` unconditionally trusts `X-Forwarded-For` / `X-Forwarded-Host`, enabling IP spoofing against `RateLimitFilter` (and host-header poisoning if `AZBLOG_PUBLIC_BASE_URL` is unset).
  2. `SecurityConfig` enables `.httpBasic(...)`, but `RateLimitFilter#classify` only throttles `POST /admin/login` at `5/min`—allowing `Authorization: Basic` brute-force against `/admin/**` at `150/min`.
  3. `RateLimitFilter#evictIfOversized` calls `buckets.clear()` when `maxKeys` is exceeded, allowing an attacker to wipe all active buckets and reset their own rate limit.
- **Action items:**
  - [x] Route any request carrying an `Authorization` header (or unauthenticated `/admin/**` requests) into the `login` bucket—or remove `.httpBasic(...)` if unused.
  - [x] Replace `ConcurrentHashMap` + `buckets.clear()` with a bounded **Caffeine** cache (`maximumSize(10_000)`, `expireAfterAccess(5 min)`).
  - [x] Switch Docker/Caddy deployments to `server.forward-headers-strategy: native` + configured `server.tomcat.remoteip.internal-proxies`, and set `header_up X-Forwarded-For {remote_host}` in `deploy/Caddyfile`. *(Verify Heroku router IP behavior before changing the Heroku profile.)*

### 3. Strict `http`/`https` URL Scheme Validation (Prevent Stored XSS)
- **Status:** ✅ Done
- **Where:** `ingestion/UrlNormalizer.java`, `author/Author.java`, `author/AuthorSeeder.java`, `static/js/bookmarks.js`
- **Issue:** `UrlNormalizer#normalize` returns `rawUrl.trim()` untouched when `uri.getHost() == null` (e.g., `javascript:alert(1)` or `data:text/html,...`). Unvalidated `canonicalUrl`, `waybackUrl`, `externalLinks`, and `avatarUrl` values are rendered into `href` attributes across Thymeleaf templates and `bookmarks.js`.
- **Action items:**
  - [x] Add `UrlNormalizer.isHttpUrl(...)` and reject non-`http(s)` URLs in `UrlNormalizer` / `RawPost` ingestion.
  - [x] Validate `externalLinks` and `avatarUrl` in `AuthorSeeder` and `Author#getPublicExternalLinks()`.
  - [x] Add a `https?://` scheme guard before rendering `href` in `static/js/bookmarks.js`.

### 4. Async Background Job Runner & Scheduled Ingestion
- **Status:** ✅ Done
- **Where:** `triage/AdminJobConfig.java`, `triage/AdminJobCoordinator.java`, `ingestion/ScheduledIngestionJob.java`, `web/AdminTriageController.java`, `ingestion/IngestionOrchestrator.java`, `media/MediaBackfillService.java`, `link/PostLinkService.java`, `link/ExternalLinkCheckService.java`
- **Issue:** Long-running admin tasks (`ingestAll`, `ingestBlog`, `backfillBlogMedia`, `backfillBlogVideos`, `resolveLinks`, `checkExternalLinks`, `refreshMetadata`) run synchronously on Tomcat HTTP threads, hitting Heroku's 30s timeout (`H12`) and browser/proxy timeouts, holding `synchronized` monitors, and risking overlapping duplicate runs.
- **Action items:**
  - [x] Introduce an `AdminJobCoordinator` backed by a Spring-managed Java 21 virtual-thread `TaskExecutor` (plus optional `background_jobs` Flyway table for history across restarts) with single-run locking per job key.
  - [x] Make admin POST endpoints enqueue jobs immediately and redirect to `/admin/triage` with a live/last job status banner.
  - [x] Add a configurable `@Scheduled` job (disabled in tests) to automatically ingest `ACTIVE` blogs.

### 5. Search Performance vs. `statement_timeout = 5s`
- **Status:** ✅ Done
- **Where:** `post/FeedQueryRepository.java`, `application-prod.yml`, `db/migration/V5__topics_authors_and_search.sql`, `db/migration/V9__search_and_link_indexes.sql`
- **Issue:** `FeedQueryRepository#findPublicFeedPage` `OR`s indexed `tsvector` / title trigram checks with unindexed `LIKE '%q%'` scans over `excerpt` and `left(raw_text, 100000)` (twice: `COUNT(*)` + `SELECT`), forcing full-table scans + TOAST decompression that will hit `statement_timeout = '5s'`. Also, `LOWER(b.slug) = LOWER(:sourceSlug)` defeats B-tree indexes on lowercase `slug` columns.
- **Action items:**
  - [x] Remove `LIKE` on `raw_text` and `excerpt` from `WHERE` and `ORDER BY`; use the existing GIN `idx_posts_fts` index (with sanitized Java-built prefix `to_tsquery` tokens `[a-z0-9]+:*` joined with `&` for Azerbaijani suffixes).
  - [x] Keep trigram / `LIKE` matching on indexed `az_normalize(p.title)` and add a Flyway `V9` GIN trigram index on `authors(az_normalize(display_name))` plus a partial index on `post_links` (`WHERE target_post_id IS NULL AND target_blog_id IS NULL`).
  - [x] Replace `LOWER(b.slug) = LOWER(:sourceSlug)` (and `t.slug`, `a.slug`) with `b.slug = LOWER(:sourceSlug)`.

### 6. Startup Backfill Memory & Boot Safety (`Sprint2BackfillRunner`)
- **Status:** ✅ Done (startup backfill fixed; lazy `raw_text` table deferred to Sprint 4)
- **Where:** `author/Sprint2BackfillRunner.java`, `topic/TopicService.java`
- **Issue:** On every startup, `Sprint2BackfillRunner#run` opens a single `@Transactional` block and calls `postRepository.findAllWithBlog()` **twice** (once for authors, once in `classifyMissingPosts()`), loading every `Post` and its `raw_text` into Hibernate's persistence context—risking `statement_timeout`, Docker startup-probe failure, or OOM on small dynos.
- **Action items:**
  - [x] Query only rows missing `author_id` or `post_topics` in bounded pages (e.g., 200 per transaction via `TransactionTemplate`).
  - [x] Gate startup backfill behind a config flag (`azblog.backfill.on-startup=false` in `prod`) so normal restarts are instant.
  - [ ] Longer term: move `raw_text` out of the hot `posts` entity into a separate lazy table (aligning with `post_index` in Sprint 4).

---

## P1 — Concurrency, Caching & Testing

### 7. Concurrency, Thread-Pool & `HttpClient` Lifecycle Fixes
- **Status:** ✅ Done
- **Where:** `link/ExternalLinkCheckService.java`, `media/MediaBackfillService.java`, `media/MediaPreservationService.java`, `media/LocalFileMediaStorage.java`, `ingestion/IngestionHttpClient.java`
- **Issue:**
  1. `ExternalLinkCheckService#lastWaybackCallMs` is an unsynchronized mutable `long` on a singleton bean.
  2. `MediaBackfillService` (6-thread pool) invokes `MediaPreservationService` (nested 6-thread pool) = up to 36 concurrent threads saturating HikariCP (`maximum-pool-size: 10`).
  3. `LocalFileMediaStorage#store` uses `synchronized (this)` around disk I/O (serializing writes and pinning Java 21 virtual threads).
  4. Three `java.net.http.HttpClient` instances are never closed on shutdown, and `IngestionHttpClient` ignores `Retry-After` headers and has no circuit breaker for prolonged Archive.org `503`s.
- **Action items:**
  - [x] Remove the nested `ExecutorService` inside `MediaPreservationService` (use a shared bounded executor / `Semaphore`), and guard `ExternalLinkCheckService` via single-run locking.
  - [x] Make `LocalFileMediaStorage#store` lock-free using unique temp files + atomic move (`ATOMIC_MOVE` with fallback).
  - [x] Implement `AutoCloseable` on `IngestionHttpClient` and `ExternalLinkCheckService`, respect capped `Retry-After` on `429`/`503`, and fail fast after N consecutive upstream `503`/timeout errors.

### 8. Atomic Post Persistence & Per-Post Error Isolation During Ingestion
- **Status:** ✅ Done
- **Where:** `ingestion/IngestionOrchestrator.java` (`ingestBlogInternal`, `persistNewPost`)
- **Issue:** `persistNewPost` commits `posts`, `post_topics`, and `archived_bodies` in separate transactions (a failure mid-way leaves an orphaned `Post` without its mirrored body), and `onPost` has no per-post `try/catch` (one malformed post aborts the entire blog run).
- **Action items:**
  - [x] Wrap DB writes (`post` + `topics` + `archivedBody`) inside a single `TransactionTemplate.execute(...)` call, keeping `mediaPreservationService` HTTP I/O strictly *outside* the DB transaction.
  - [x] Wrap each `onPost` invocation in a `try/catch` that logs and counts failed items without aborting the rest of the blog run.

### 9. Daily Homepage Caching & Removing Unused `blogs` Queries
- **Status:** ✅ Done
- **Where:** `post/FeedQueryRepository.java`, `web/FeedController.java`, `templates/fragments/layout.html`, `topic/TopicService.java`
- **Issue:** `findRankedPage` loads all public posts on every `GET /` despite daily-deterministic ranking; `topicService.getPublicTopicSummaries()` runs a multi-table `GROUP BY` on every homepage load; and `FeedController` queries `blogRepository.findAllByOrderByNameAsc()` on every route to pass `blogs` into `layout.html :: header`, where `blogs` is never referenced.
- **Action items:**
  - [x] Add `spring-boot-starter-cache` + Caffeine to cache daily ranked IDs `(mode, topicSlug, day)` and `getPublicTopicSummaries()`, evicting on triage/ingest mutations.
  - [x] Remove the unused `blogs` parameter from `layout.html :: header` and stop querying `blogRepository` on `/saved`, `/posts/{id}`, `/authors`, and `/authors/{slug}` (only resolve source name on `/` when `source` is present).

### 10. Testcontainers Isolation, Slice Tests & GitHub Actions CI
- **Status:** ✅ Done
- **Where:** `src/test/java/com/azblog/azblog_backend/*`, `.github/workflows/ci.yml`
- **Issue:** Integration tests (`Sprint2IntegrationTest`, `TriageWorkflowTest`, `DeploymentHardeningTest`, `PostLinkSqlSmokeTest`) hit the live local dev PostgreSQL (`localhost:5432/azblog`), depend on crawled local counts/slugs, and commit mutations to dev data. Unit tests in the root package also rely on reflection (`setAccessible(true)`) and hand-rolled `Proxy.newProxyInstance` stubs.
- **Action items:**
  - [x] Add `spring-boot-testcontainers` + `org.testcontainers:postgresql` (`pgvector/pgvector:pg17` with `@ServiceConnection`) and deterministic test fixtures so `./mvnw test` is repeatable anywhere.
  - [x] Move root-package unit tests (`CrossLinkTest`, `FeedRankingServiceTest`, `AuthorResolutionAndProfileTest`, `MediaPreservationAndHybridHostingTest`) into matching subpackages to remove reflection and replace manual proxies with Mockito.
  - [x] Add fast `@WebMvcTest` slice tests for controller/security edge cases.
  - [x] Add `.github/workflows/ci.yml` running `./mvnw test` and verifying `docker build .` on every push/PR.

---

## P2 — Code Structure & Maintainability

### 11. Centralized Exception Handling & Bean Validation
- **Status:** ✅ Done
- **Where:** `web/GlobalExceptionHandler.java`, `web/ResourceNotFoundException.java`, `web/BookmarkApiController.java`, `triage/TriageService.java`, `topic/TopicService.java`, `*Properties.java`
- **Issue:** Services throw `IllegalArgumentException` for missing IDs (producing HTTP `500` instead of `404`), invalid enum params aren't handled cleanly for AJAX callers, and `spring-boot-starter-validation` is on the classpath with zero `@Valid` / `@Validated` usage.
- **Action items:**
  - [x] Introduce `ResourceNotFoundException` (`404`) and a `@ControllerAdvice` returning JSON for AJAX/API requests and editorial error templates for browsers.
  - [x] Add `@Validated` + constraints on `*Properties` classes and `@Valid` + `@Size(max = 500)` on `BookmarkApiController.BatchRequest`.

### 12. Replace `@Transient` Entity Hydration with Immutable View DTOs
- **Status:** ✅ Done
- **Where:** `post/Post.java`, `post/PostService.java`, `post/FeedQueryRepository.java`, `post/PostCardView.java`, `post/PostReaderView.java`, `triage/TriagePostView.java`, `triage/TriageService.java`
- **Issue:** Passing JPA `Post` entities directly into Thymeleaf requires manual post-query hydration of `@Transient` fields (`effectiveHostingMode`, `canonicalTopics`) and fetches large unused `raw_text` columns on every feed page.
- **Action items:**
  - [x] Introduce immutable Java record projections (`PostCardView`, `PostReaderView`, `TriagePostView`) excluding `rawText` on list views, keeping JPA entities strictly inside the service/persistence layer.

### 13. Eliminate Batch N+1 Queries
- **Status:** ✅ Done
- **Where:** `media/MediaBackfillService.java`, `link/PostLinkService.java`, `link/PostLinkRepository.java`, `ingestion/IngestionOrchestrator.java`, `triage/TriageService.java`
- **Issue:** Per-post `archivedBodyRepository.findById(...)` loops in `MediaBackfillService` and `PostLinkService#resolveAll`, single-row `INSERT ... ON CONFLICT` loops in `PostLinkRepository#replaceLinks`, 5–6 queries per post in `refreshExistingMetadata`, and duplicate `post_topics` fetches in `AdminTriageController#triage`.
- **Action items:**
  - [x] Batch-load `ArchivedBody` rows via `findAllById(...)`, preload `Map<String, Topic>` before loops, use `jdbc.batchUpdate` in `PostLinkRepository#replaceLinks`, and compute `manualTopicPostIds` from the single `post_topics` query already executed in `TriageService`.

### 14. Decompose `ContentExtractor` & Remove Duplication
- **Status:** ✅ Done
- **Where:** `ingestion/ContentExtractor.java`, `text/AzTextNormalizer.java`, `text/HtmlEmphasisNormalizer.java`, `author/AuthorNameNormalizer.java`, `post/MarkdownRendererService.java`, `topic/TopicClassifier.java`, `media/MediaPreservationService.java`, `media/ImageMagicByteValidator.java`, `media/WaybackCdxMediaLookup.java`
- **Issue:** `ContentExtractor` mixes HTML extraction, image/video cleanup, and Azerbaijani author normalization (forcing `author/` to depend on `ingestion/`). `normalizeExcessiveEmphasis` is duplicated verbatim between `ContentExtractor` and `MarkdownRendererService`, and `author`/`post` reach into `topic/TopicClassifier#azNormalize`.
- **Action items:**
  - [x] Extract `AzTextNormalizer` (shared `azNormalize` & transliteration), `AuthorNameNormalizer` (in `author/`), and `HtmlEmphasisNormalizer` (shared by `ContentExtractor` and `MarkdownRendererService`).
  - [x] Extract `ImageMagicByteValidator` and `WaybackCdxMediaLookup` from `MediaPreservationService`.

### 15. Prune Unused Dependencies & Dead Repository Queries
- **Status:** ✅ Done
- **Where:** `pom.xml`, `application.yml`, `post/PostRepository.java`
- **Issue:** Unused `spring-ai-starter-model-google-genai` and `spring-ai-starter-model-ollama` bloat the JAR and require 14 manual auto-configuration exclusions; 5 legacy Sprint 1/2 query methods remain unused in `PostRepository`.
- **Action items:**
  - [x] Remove unused Spring AI starters from `pom.xml` and their 14 exclusions from `application.yml` until Sprint 4 semantic search begins.
  - [x] Delete unused legacy query methods in `PostRepository` (`findPublicPosts`, `searchPublicPostIds`, `findDistinctPublicAuthorsWithCounts`, `findPublicAuthorSourcePairs`, and unused unpaginated triage helpers).

---

## P3 — Defense-in-Depth, SEO & Ops Polish

### 16. Strict Content-Security-Policy (`script-src 'self'`)
- **Status:** ✅ Done
- **Where:** `security/SecurityConfig.java`, `templates/fragments/layout.html`, `post-card.html`, `triage.html`, `reader.html`, `authors/index.html`
- **Action items:**
  - [x] Move inline `<script>` blocks and inline `onclick`/`onerror` attributes into static JS files under `static/js/`.
  - [x] Tighten CSP in `SecurityConfig` to enforce `default-src 'self'`, `script-src 'self'`, `form-action 'self'`, and allowlisted `frame-src` (YouTube-nocookie, Vimeo, Dailymotion).

### 17. Dynamic `/sitemap.xml` & Public `/feed.xml`
- **Status:** ✅ Done
- **Action items:**
  - [x] Add a cached `GET /sitemap.xml` listing `/`, `/authors`, `/authors/{slug}`, and all public mirrored `/posts/{id}` with `<lastmod>`.
  - [x] Add a `GET /feed.xml` RSS/Atom feed of recently curated public posts.

### 18. Observability, Media CDN, Immutable Properties & Hygiene
- **Status:** ✅ Done (CDN custom domain deferred to infra setup)
- **Action items:**
  - [x] Enable Spring Boot structured JSON logging (`logging.structured.format.console: ecs` or `logstash`) and `management.endpoint.health.probes.enabled: true` in `application-prod.yml`.
  - [x] Migrate simple `*Properties` classes to immutable `@Validated` Java records.
  - [ ] Serve production S3/R2 media via a public CDN custom domain (Cloudflare R2 / CloudFront) instead of `302` presigned redirects in `MediaController` (also avoids leaking raw S3 `NoSuchKey` XML on nonexistent keys).
  - [x] Rename `src/main/resources/static/images/placeholders/banner-iamge-5.jpeg` to `banner-image-5.jpeg`.
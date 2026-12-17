---

## 15. Async Background Job Runner & Scheduled Ingestion — ⏳ Planned

### Problem
- Long-running admin operations in `AdminTriageController` (`POST /admin/ingest-all`, `POST /admin/ingest/{blogId}?all=true`, `POST /admin/media/backfill-all`, `POST /admin/links/resolve`, `POST /admin/links/check-external`) currently execute synchronously on Tomcat HTTP request threads.
- This risks 30-second router timeouts on Heroku (`H12`) and browser/proxy timeouts behind Caddy. In addition, `IngestionOrchestrator` relies on `synchronized` methods, while `MediaBackfillService` creates per-request thread pools without a global lock against duplicate submissions.

### Implementation Sketch
- Add a Flyway migration for a lightweight `background_jobs` table (`id`, `job_type`, `target_id`, `status`, `summary`, `error_message`, `started_at`, `finished_at`).
- Run admin ingestion, media backfill, and link-checking tasks asynchronously on a bounded Spring `TaskExecutor` (rejecting or queueing duplicate jobs for the same target) and immediately redirect `/admin/**` POST actions with a live job-status panel in `/admin/triage`.
- Add a configurable `@Scheduled` job (disabled in tests) to automatically ingest `ACTIVE` blogs on a cadence without manual triggers.

---

## 16. Query Scalability, Startup Memory & Daily Feed Caching — ⏳ Planned

### Problem
- **Search timeout risk:** `FeedQueryRepository` runs `az_normalize(left(COALESCE(p.raw_text, ''), 100000)) LIKE :qPattern` on every search request, forcing a sequential scan that cannot use the `idx_posts_fts` GIN index and will eventually hit the 5-second `statement_timeout` in `application-prod.yml`.
- **Homepage load:** `FeedQueryRepository.findRankedPage` loads all matching public posts into memory and re-runs `FeedRankingService.rank(...)` on every `GET /` request, even though the ranking is deterministic for the entire day (`Asia/Baku`).
- **Startup heap pressure:** `Sprint2BackfillRunner` runs on every boot and calls `postRepository.findAllWithBlog()`, loading every `Post`—including large `raw_text` payloads—into JVM memory just to check for missing `author_id` links.

### Implementation Sketch
- Remove the `LIKE` clause on `raw_text` in `FeedQueryRepository` and rely on `idx_posts_fts` (`tsvector` + `plainto_tsquery`) for body matching, keeping trigram/`LIKE` matching scoped to `title` and `author`.
- Add a short-TTL **Caffeine** cache around `findRankedPage` keyed by `(mode, topic, day)` and evict entries when posts are ingested, published, featured, or rejected.
- Scope `Sprint2BackfillRunner` queries strictly to missing rows (`WHERE p.author_id IS NULL`) or gate backfills behind an explicit CLI flag/admin action rather than running on every production restart. Longer term, move `raw_text` out of the hot `posts` entity into a separate lazy table.

---

## 17. Reproducible Integration Tests (Testcontainers) & CI — ⏳ Planned

### Problem
- Integration tests (`Sprint2IntegrationTest`, `TriageWorkflowTest`, `DeploymentHardeningTest`, `PostLinkSqlSmokeTest`) currently run against the live local development PostgreSQL database (`localhost:5432/azblog`), depend on crawled local data counts/slugs, and temporarily mutate live rows.

### Implementation Sketch
- Add **Testcontainers** (`pgvector/pgvector:pg17`) with an `application-test.yml` profile and small, deterministic test fixtures so `./mvnw test` is 100% isolated and repeatable on any machine.
- Add a GitHub Actions CI workflow (`.github/workflows/ci.yml`) running `./mvnw test` and verifying the production `Dockerfile` build on every push/PR.

---

## 18. View DTOs, Service Decomposition & Error Handling Cleanup — ⏳ Planned

### Idea
- Tighten internal code boundaries and remove technical debt accumulated during rapid v1 iteration.

### Implementation Sketch
- **Immutable View DTOs:** Replace `@Transient` post-query entity hydration (`Post.effectiveHostingMode`, `Post.canonicalTopics`) with immutable Java records (`PostCardView`, `PostReaderView`) returned by `PostService` so templates never touch JPA entities directly and unhydrated fields become impossible by construction.
- **Decompose large services:**
  - Split `ContentExtractor` by moving bilingual/canonical author logic (`normalizeAuthor`, `resolveCanonicalAuthor`, `authorMatchKey`) into `AuthorNameNormalizer` inside the `author` package, and extracting `VideoEmbedExtractor` and `HtmlImageNormalizer`.
  - Split `MediaPreservationService` by extracting `ImageMagicByteValidator` and `WaybackCdxMediaLookup`.
- **Clean HTTP error mapping:** Replace `IllegalArgumentException` in `TriageService`, `TopicService`, and `IngestionOrchestrator` with a domain `ResourceNotFoundException` mapped to HTTP `404` via `@ControllerAdvice` (instead of `500`).
- **Lean dependencies:** Remove the currently unused `spring-ai-starter-model-google-genai` and `spring-ai-starter-model-ollama` dependencies from `pom.xml` (and the 14 auto-configuration exclusions in `application.yml`) until Sprint 4 semantic embeddings are implemented.

---

## 19. Strict CSP, SEO Feeds, Structured Logging & Media CDN — ⏳ Planned

### Idea
- Finish production-grade security, discoverability, observability, and asset-delivery polish.

### Implementation Sketch
- **Strict Content-Security-Policy:** Move inline `<script>` blocks and inline `onclick`/`onerror` attributes out of Thymeleaf templates (`layout.html`, `post-card.html`, `triage.html`, `reader.html`, `authors/index.html`) into `static/js/` so `SecurityConfig` can enforce `script-src 'self'`.
- **Dynamic `/sitemap.xml` & `/feed.xml`:** Expose a generated XML sitemap (covering `/`, `/authors`, `/authors/{slug}`, and mirrored `/posts/{id}`) and an RSS feed of newly curated posts to complement existing `PageMetaFactory` OpenGraph/canonical tags and `robots.txt`.
- **Structured JSON logging:** Enable Spring Boot's built-in structured console logging (`logging.structured.format.console: ecs` or `logstash`) in `application-prod.yml`.
- **Direct Media CDN:** Replace `302` presigned S3 redirects in `MediaController` / `S3MediaStorage` with a public CDN custom domain (Cloudflare R2 or CloudFront) to eliminate redirect latency on mobile.
- **Asset hygiene:** Rename `static/images/placeholders/banner-iamge-5.jpeg` to `banner-image-5.jpeg`.
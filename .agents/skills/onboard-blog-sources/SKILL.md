---
name: onboard-blog-sources
description: >-
  Onboards new Azerbaijani blog sources and authors into azblog deployment
  configs (sources.yaml, authors.yaml, SOURCES_BACKLOG.md). Runs read-only
  metadata probes first to verify reachability, detect Blogger/WordPress/Wayback
  post counts, archived feeds, and author handles, registers clean entries,
  validates YAML and unit tests, and reports the upfront unique post-count
  table plus git push command in chat (never pushing or ingesting locally
  unless explicitly asked). Use when the user asks to add N sources or specific
  blogs/authors to the deployment.
---

# Onboard Blog Sources (azblog)

Adds verified blog sources and unified author profiles to the `azblog-backend`
deployment configuration with upfront, read-only post-count reporting in chat.

## When to Use

- User asks to add a batch of sources from `SOURCES_BACKLOG.md` (e.g., *"add 10
  more sources to the deployment"*, *"select 5 more blogs and include X"*).
- User gives one or more specific blog URLs / authors to register for Heroku
  ingestion.

## Guardrails

- **Read-only probing only:** Never run local ingestion or push to Heroku
  automatically unless the user explicitly asks to.
- **No bare `Invoke-WebRequest`:** Always use `curl.exe` (handled by
  [probe_sources.ps1](./scripts/probe_sources.ps1)).
- **Clean source names:** Do not append `(Blogspot)` or platform suffixes to
  `name:` unless disambiguating two active sources for the same author on
  different domains.
- **Multi-author blogs:** Omit top-level `author:` in `sources.yaml` so
  per-post authors are preserved instead of overwritten.
- **Author handles & aliases:** Always capture discovered Blogger/WordPress
  display handles (e.g., `e-Kamal`, `Analoqlu`, `netolchok`) in `authors.yaml`
  `aliases:` so posts unify cleanly under a single canonical `/authors/<slug>`.
- **Watch for traps:** Automatically skip or flag dead/empty blogs, hijacked or
  repurposed domains (require explicit `wayback_to:` cutoff if onboarding from
  Wayback), and giant multi-author aggregators (`>5,000` posts like `Litparad`)
  unless explicitly requested.

## Step-by-Step Workflow

### 1. Read Current Registry & Backlog

Read in parallel:
- `SOURCES_BACKLOG.md`
- `src/main/resources/sources.yaml`
- `src/main/resources/authors.yaml`

Select the requested number of un-onboarded candidates (prioritizing any blogs
or authors explicitly named by the user, then live `BLOGGER_ATOM` /
`WORDPRESS_COM_API` sources, then clean `WAYBACK_CDX` archives without
repurposed-domain issues). Confirm none of the candidate `base_url`s are already
present in `sources.yaml`.

### 2. Probe Unique Post Counts & Metadata (Read-Only)

Run [probe_sources.ps1](./scripts/probe_sources.ps1) against all candidate URLs,
writing detailed JSON to the conversation scratch folder:

```powershell
powershell -ExecutionPolicy Bypass -File .agents/skills/onboard-blog-sources/scripts/probe_sources.ps1 `
  -Urls "https://example1.blogspot.com/,https://example2.wordpress.com/" `
  -Output "<scratchDir>/source_probe.json"
```

Review the probe output before editing files:
- **`BLOGGER_ATOM`:** Exact `totalPosts`, `latestPublished`, `title`, and
  `authorName`. If live feed returns 404/error, the script automatically falls
  back to Wayback CDX and flags `DEAD_USE_WAYBACK`.
- **`WORDPRESS_COM_API`:** Exact `totalPosts` (`found`), `latestPublished`,
  `authorName`, and `authorLogin`. If private/deleted, falls back to Wayback CDX
  and flags `PRIVATE_OR_DELETED_USE_WAYBACK`.
- **`WORDPRESS_API`:** Reads `X-WP-Total` header from `/wp-json/wp/v2/posts`.
- **`WAYBACK_CDX`:** Reports `rawHtmlUrls`, `approxPostUrls` (matching
  `/YYYY/MM/...`), and `archivedFeedCaptures` (`/feeds/posts/default` or
  `/feed/` snapshots — crucial for recovering full text on Blogger Dynamic Views
  blogs). If Archive.org returns 503 (`IA_TEMPORARILY_OFFLINE`), note it clearly
  in the chat table and warn the user to wait before triggering `Hamısını çək`
  on those Wayback entries.
- If any candidate turns out to be empty (`0` posts), spam/repurposed without a
  known `wayback_to` cutoff, or completely unarchived, **swap it** for the next
  clean backlog candidate and probe the replacement so the final batch has the
  exact requested count of usable sources.

### 3. Update Registry Files in Parallel

Edit all three files in the same turn:

1. **`src/main/resources/sources.yaml`**:
   - **Live Blogspot (`BLOGGER_ATOM`):**
     ```yaml
       - name: "Author / Blog Name"
         author: "Canonical Author" # omit for multi-author blogs
         base_url: "https://<host>/"
         ingest_method: BLOGGER_ATOM
         hosting_mode: EXTERNAL_LINK
         activity_status: DORMANT_LIVE # ACTIVE only if posting recently
         mirror_before_date: "2015-01-01"
         requires_triage: true
         extraction_config:
           content_selector: "#Blog1 .post-body, .post-body[id^='post-body-']"
           exclude_url_patterns:
             - "/search/"
             - "/p/"
             - "/feeds/"
     ```
   - **Live WordPress.com (`WORDPRESS_COM_API`):**
     ```yaml
       - name: "Author / Blog Name"
         author: "Canonical Author" # omit for multi-author blogs
         base_url: "https://<host>/"
         ingest_method: WORDPRESS_COM_API
         hosting_mode: EXTERNAL_LINK
         activity_status: DORMANT_LIVE
         mirror_before_date: "2015-01-01"
         requires_triage: true
     ```
   - **Archived Wayback (`WAYBACK_CDX`):**
     ```yaml
       - name: "Author / Blog Name"
         author: "Canonical Author" # omit for multi-author blogs
         base_url: "http://<host>/"
         ingest_method: WAYBACK_CDX
         hosting_mode: ARCHIVED_MIRROR
         activity_status: ARCHIVED_ONLY
         requires_triage: true
         extraction_config:
           # wayback_to: "YYYYMMDD"  # required if domain was later repurposed
           content_selector: "article div.entry-content, div.entry-content, div.entry, div.post-content" # or Blogspot .post-body selectors for .blogspot.
           exclude_url_patterns:
             - "/tag/"
             - "/category/"
             - "/page/"
             - "/feed/"
             - "/wp-"
             - "/author/"
             - "/comments/"
             - "/xmlrpc"
             - "/osd.xml"
             - "/amp/"
     ```

2. **`src/main/resources/authors.yaml`**:
   - Reuse existing canonical author entries when the author is already present
     (adding any newly discovered handles/subdomain aliases from the probe).
   - Otherwise add a new entry with `display_name`, ASCII-normalized hyphenated
     `slug`, and `aliases` (ASCII spelling variants + blog subdomain + probed
     author handle/login).
   - Skip adding a synthetic author entry for multi-author blogs.

3. **`SOURCES_BACKLOG.md`**:
   - Move onboarded sources from Sections 2/3/4 into Section 1 with verified
     post counts (`~N *(pending ingest)*`), ingest method, hosting mode, and
     author slug.
   - Update all section header counts and the **Inventory Summary** table at the
     bottom.

### 4. Validate YAML & Run Unit Tests

Run both in parallel:
1. Registry uniqueness check via
   [validate_registry.ps1](./scripts/validate_registry.ps1):
   ```powershell
   powershell -ExecutionPolicy Bypass -File .agents/skills/onboard-blog-sources/scripts/validate_registry.ps1
   ```
   Confirm zero duplicate source names, zero duplicate `base_url`s, and zero
   duplicate author slugs.
2. Author/YAML unit test (with static `byte-buddy-agent` to avoid Windows
   sandbox pipe issues):
   ```powershell
   .\mvnw.cmd -o test "-Dtest=AuthorResolutionAndProfileTest" "-Daether.syncContext.named.factory=noop" "-DargLine=-javaagent:C:/Users/muzaf/.m2/repository/net/bytebuddy/byte-buddy-agent/1.18.17/byte-buddy-agent-1.18.17.jar"
   ```

### 5. Present Upfront Post-Count Summary & Push Command in Chat

Always present a concise, scannable Markdown table directly in chat containing:
- `#`, **Source / Author**, **URL**, **Method**, **Unique Posts** (exact for
  live APIs/feeds; `~approx_posts` + `raw_html` + `archived_feeds` for Wayback),
  **Author Mapping** (`New: <slug>`, `Existing: <slug>`, or `Multi-author`), and
  **Details / Warnings** (latest post date, photo-heavy note, or IA 503 notice).
- **Batch Total** (exact live posts + estimated Wayback posts) and updated
  registry totals (`sources=X`, `authors=Y`).
- Test pass confirmation.
- Ready-to-run PowerShell deploy block (never executed by the agent):
  ```powershell
  git add src/main/resources/sources.yaml src/main/resources/authors.yaml SOURCES_BACKLOG.md
  git commit -m "Add N new blog sources"
  git push heroku master
  ```

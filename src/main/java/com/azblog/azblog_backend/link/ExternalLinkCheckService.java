package com.azblog.azblog_backend.link;

import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.media.WaybackUrlResolver;
import com.azblog.azblog_backend.security.OutboundUrlGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.net.ssl.SSLException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Two-phase external link checker:
 * <ol>
 *   <li>Phase 1 (fast parallel HTTP probing): classifies live URLs and upgrades redirects that land
 *       on internal azblog posts/blogs without blocking on Wayback API calls.</li>
 *   <li>Phase 2 (polite, rate-limit-safe Wayback rescue): runs sequentially on dead URLs using the
 *       Wayback Availability API with CDX fallback. Never marks rate-limited URLs as dead.</li>
 * </ol>
 */
@Service
public class ExternalLinkCheckService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ExternalLinkCheckService.class);
    static final Duration RECHECK_TTL = Duration.ofDays(60);
    private static final int PROBE_CONCURRENCY = 12;
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(8);
    private static final Duration WAYBACK_TIMEOUT = Duration.ofSeconds(12);
    private static final long WAYBACK_GAP_MS = 1000L;

    private static final Pattern WAYBACK_CLOSEST = Pattern.compile(
            "\"closest\"\\s*:\\s*\\{[^}]*?\"url\"\\s*:\\s*\"([^\"]+)\"", Pattern.DOTALL);
    private static final Pattern WAYBACK_STATUS_200 = Pattern.compile("\"status\"\\s*:\\s*\"200\"");
    private static final Pattern CDX_ROW = Pattern.compile(
            "\\[\\s*\"(\\d{8,14})\"\\s*,\\s*\"([^\"]+)\"\\s*\\]");

    private final HttpClient http;
    private final HttpClient probeHttp;
    private final IngestionProperties properties;
    private final PostLinkRepository repository;
    private final PostLinkService postLinkService;
    private final AtomicLong nextWaybackAllowedMs = new AtomicLong(0L);
    private final AtomicBoolean running = new AtomicBoolean(false);

    public ExternalLinkCheckService(IngestionProperties properties,
                                    PostLinkRepository repository,
                                    PostLinkService postLinkService) {
        this.properties = properties;
        this.repository = repository;
        this.postLinkService = postLinkService;
        this.http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(6))
                .build();
        this.probeHttp = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(6))
                .build();
    }

    public record CheckSummary(int checked, int live, int rescued, int deadUnarchived, int upgradedInternal, int skipped) {
    }

    private record ProbeResult(Integer status, URI finalUri, boolean networkUnreachable) {
    }

    private record DeadCandidate(PostLinkRepository.PendingUrl pending, String targetUrl, Integer httpStatus) {
    }

    private enum LookupOutcome { FOUND, NOT_FOUND, RATE_LIMITED }

    private record WaybackLookup(LookupOutcome outcome, String url) {
        static WaybackLookup found(String url) { return new WaybackLookup(LookupOutcome.FOUND, url); }
        static WaybackLookup notFound() { return new WaybackLookup(LookupOutcome.NOT_FOUND, null); }
        static WaybackLookup rateLimited() { return new WaybackLookup(LookupOutcome.RATE_LIMITED, null); }
    }

    @Override
    public void close() {
        http.close();
        probeHttp.close();
    }

    public CheckSummary checkPending(int limit) {
        if (!running.compareAndSet(false, true)) {
            log.warn("External link check skipped because a run is already in progress");
            return new CheckSummary(0, 0, 0, 0, 0, 0);
        }
        try {
            return checkPendingInternal(limit);
        } finally {
            running.set(false);
        }
    }

    private CheckSummary checkPendingInternal(int limit) {
        List<PostLinkRepository.PendingUrl> pending =
                repository.findPendingExternal(limit, Instant.now().minus(RECHECK_TTL));
        if (pending.isEmpty()) {
            return new CheckSummary(0, 0, 0, 0, 0, 0);
        }

        PostLinkService.LinkIndex internalIndex = postLinkService.buildIndex();
        Set<String> unreachableHosts = ConcurrentHashMap.newKeySet();
        Queue<DeadCandidate> deadQueue = new ConcurrentLinkedQueue<>();

        AtomicInteger live = new AtomicInteger();
        AtomicInteger rescued = new AtomicInteger();
        AtomicInteger dead = new AtomicInteger();
        AtomicInteger upgraded = new AtomicInteger();
        AtomicInteger skipped = new AtomicInteger();
        AtomicInteger probed = new AtomicInteger();
        int total = pending.size();

        // Phase 1: fast parallel live HTTP probes
        ExecutorService probePool = Executors.newFixedThreadPool(PROBE_CONCURRENCY);
        try {
            List<Future<?>> futures = new ArrayList<>(total);
            for (PostLinkRepository.PendingUrl p : pending) {
                futures.add(probePool.submit(() -> {
                    try {
                        probeOne(p, internalIndex, unreachableHosts, deadQueue, live, upgraded, skipped);
                    } catch (RuntimeException e) {
                        log.warn("Probe failed for {}: {}", p.url(), e.toString());
                        skipped.incrementAndGet();
                    } finally {
                        int n = probed.incrementAndGet();
                        if (n % 100 == 0 || n == total) {
                            log.info("Phase 1 HTTP probe progress: {}/{} (live={}, internal={}, deadToRescue={}, skipped={})",
                                    n, total, live.get(), upgraded.get(), deadQueue.size(), skipped.get());
                        }
                    }
                }));
            }
            awaitAll(futures);
        } finally {
            probePool.shutdownNow();
        }

        // Phase 2: polite sequential Wayback rescue for dead URLs
        List<DeadCandidate> deadList = new ArrayList<>(deadQueue);
        int deadTotal = deadList.size();
        if (!deadList.isEmpty()) {
            log.info("Phase 2 Wayback rescue starting for {} dead URLs", deadTotal);
            AtomicBoolean cdxDisabled = new AtomicBoolean(false);
            int wbDone = 0;
            for (DeadCandidate dc : deadList) {
                wbDone++;
                WaybackLookup lookup = findWaybackPolite(dc.targetUrl(), dc.pending().earliestPublished(), cdxDisabled);
                if (lookup.outcome() == LookupOutcome.FOUND) {
                    repository.saveCheckResult(dc.pending().normalizedUrl(), "WAYBACK_RESCUED", dc.httpStatus(), lookup.url());
                    rescued.incrementAndGet();
                } else if (lookup.outcome() == LookupOutcome.NOT_FOUND) {
                    repository.saveCheckResult(dc.pending().normalizedUrl(), "DEAD_UNARCHIVED", dc.httpStatus(), null);
                    dead.incrementAndGet();
                } else {
                    // Rate-limited: leave UNCHECKED (checked_at NULL) so it can be retried cleanly later
                    skipped.incrementAndGet();
                }
                if (wbDone % 25 == 0 || wbDone == deadTotal) {
                    log.info("Phase 2 Wayback rescue progress: {}/{} (rescued={}, unarchived={}, skipped={})",
                            wbDone, deadTotal, rescued.get(), dead.get(), skipped.get());
                }
            }
        }

        log.info("External link check finished: total={}, live={}, internal={}, rescued={}, dead={}, skipped={}",
                total, live.get(), upgraded.get(), rescued.get(), dead.get(), skipped.get());
        return new CheckSummary(total, live.get(), rescued.get(), dead.get(), upgraded.get(), skipped.get());
    }

    private void probeOne(PostLinkRepository.PendingUrl p,
                          PostLinkService.LinkIndex internalIndex,
                          Set<String> unreachableHosts,
                          Queue<DeadCandidate> deadQueue,
                          AtomicInteger live,
                          AtomicInteger upgraded,
                          AtomicInteger skipped) {
        URI uri = toSafeAsciiUri(p.url());
        if (uri == null || !isSafePublicHost(uri)) {
            repository.saveCheckResult(p.normalizedUrl(), "UNCHECKED", null, null);
            skipped.incrementAndGet();
            return;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith("archive.org")) {
            repository.saveCheckResult(p.normalizedUrl(), "LIVE", null, null);
            live.incrementAndGet();
            return;
        }

        ProbeResult probe;
        if (unreachableHosts.contains(host)) {
            probe = new ProbeResult(null, uri, true);
        } else {
            probe = probe(uri);
            if (probe.networkUnreachable()) {
                unreachableHosts.add(host);
            }
        }

        // Check whether a redirect hop landed on one of our own posts/blogs even if the origin host is dead
        if (probe.finalUri() != null) {
            String finalKey = PostLinkService.linkKey(probe.finalUri().toString());
            Long targetPost = internalIndex.postFor(finalKey);
            Long targetBlog = targetPost == null ? internalIndex.blogFor(finalKey) : null;
            if (targetPost != null || targetBlog != null) {
                repository.upgradeToInternal(p.normalizedUrl(), targetPost, targetBlog, probe.status());
                upgraded.incrementAndGet();
                return;
            }
        }

        if (!isDead(probe.status())) {
            repository.saveCheckResult(p.normalizedUrl(), "LIVE", probe.status(), null);
            live.incrementAndGet();
            return;
        }

        String deadTarget = probe.finalUri() != null ? probe.finalUri().toString() : p.url();
        deadQueue.add(new DeadCandidate(p, deadTarget, probe.status()));
    }

    private static void awaitAll(List<Future<?>> futures) {
        for (Future<?> f : futures) {
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ignored) {
            }
        }
    }

    /** Dead = no response at all, 404/410 or 5xx. Other codes (403, 429, 999...) are bot walls, not death. */
    static boolean isDead(Integer status) {
        return status == null || status == 404 || status == 410 || (status >= 500 && status < 600);
    }

    private ProbeResult probe(URI uri) {
        ProbeResult head = send(uri, "HEAD");
        if (head.networkUnreachable()) {
            return head;
        }
        if (head.status() != null && head.status() < 400) {
            return head;
        }
        return send(uri, "GET");
    }

    private ProbeResult send(URI startUri, String method) {
        URI current = startUri;
        for (int hop = 0; hop <= 5; hop++) {
            if (!isSafePublicHost(current)) {
                return new ProbeResult(null, current, false);
            }
            try {
                HttpRequest request = HttpRequest.newBuilder(current)
                        .timeout(PROBE_TIMEOUT)
                        .header("User-Agent", properties.getUserAgent())
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .method(method, HttpRequest.BodyPublishers.noBody())
                        .build();
                HttpResponse<Void> resp = probeHttp.send(request, HttpResponse.BodyHandlers.discarding());
                int code = resp.statusCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = resp.headers().firstValue("Location").orElse(null);
                    if (loc == null || loc.isBlank()) {
                        return new ProbeResult(code, current, false);
                    }
                    URI next = resolveRedirect(current, loc);
                    if (next == null) {
                        return new ProbeResult(code, current, false);
                    }
                    current = next;
                    continue;
                }
                return new ProbeResult(code, current, false);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new ProbeResult(null, current, false);
            } catch (Exception e) {
                return new ProbeResult(null, current, isUnreachableHostError(e));
            }
        }
        return new ProbeResult(null, current, false);
    }

    private static URI resolveRedirect(URI base, String location) {
        String trimmed = location.trim();
        URI direct = toSafeAsciiUri(trimmed);
        if (direct != null && direct.isAbsolute()) {
            return direct;
        }
        try {
            return toSafeAsciiUri(base.resolve(trimmed).toString());
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isUnreachableHostError(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof UnknownHostException
                    || cur instanceof ConnectException
                    || cur instanceof HttpConnectTimeoutException
                    || cur instanceof SSLException) {
                return true;
            }
        }
        return false;
    }

    private WaybackLookup findWaybackPolite(String rawUrl, OffsetDateTime around, AtomicBoolean cdxDisabled) {
        String clean = WaybackUrlResolver.stripWaybackPrefix(rawUrl).trim();
        String ts = around != null
                ? around.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.BASIC_ISO_DATE)
                : null;

        // 1. Availability API first (purpose-built, generous rate limit, finds closest to publish date)
        WaybackLookup avail = queryWaybackAvailability(clean, ts);
        if (avail.outcome() == LookupOutcome.FOUND || avail.outcome() == LookupOutcome.RATE_LIMITED) {
            return avail;
        }

        // 2. If URL has query string, try query-stripped availability
        String noQuery = WaybackUrlResolver.stripQueryString(clean);
        if (!noQuery.equals(clean)) {
            WaybackLookup availNoQuery = queryWaybackAvailability(noQuery, ts);
            if (availNoQuery.outcome() == LookupOutcome.FOUND || availNoQuery.outcome() == LookupOutcome.RATE_LIMITED) {
                return availNoQuery;
            }
        }

        // 3. Optional CDX fallback when Availability missed (auto-disables if CDX returns 429)
        if (!cdxDisabled.get()) {
            WaybackLookup cdx = queryWaybackCdx(clean);
            if (cdx.outcome() == LookupOutcome.FOUND) {
                return cdx;
            }
            if (cdx.outcome() == LookupOutcome.RATE_LIMITED) {
                log.warn("Wayback CDX returned 429; disabling CDX fallback for remainder of this run");
                cdxDisabled.set(true);
            }
        }
        return WaybackLookup.notFound();
    }

    private WaybackLookup queryWaybackAvailability(String url, String ts) {
        String api = "https://archive.org/wayback/available?url=" + URLEncoder.encode(url, StandardCharsets.UTF_8)
                + (ts != null ? "&timestamp=" + ts : "");
        return sendWayback(api, false);
    }

    private WaybackLookup queryWaybackCdx(String url) {
        String api = "https://web.archive.org/cdx/search/cdx?url=" + URLEncoder.encode(url, StandardCharsets.UTF_8)
                + "&output=json&filter=statuscode:200&fl=timestamp,original&limit=-1&fastLatest=true";
        return sendWayback(api, true);
    }

    private WaybackLookup sendWayback(String apiUrl, boolean isCdx) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            paceWayback();
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl))
                        .timeout(WAYBACK_TIMEOUT)
                        .header("User-Agent", properties.getUserAgent())
                        .GET().build();
                HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
                int code = resp.statusCode();
                if (code == 429 || code == 503 || code == 504) {
                    if (!isCdx && attempt < 2) {
                        Thread.sleep(5000L);
                        continue;
                    }
                    return WaybackLookup.rateLimited();
                }
                if (code != 200) {
                    return WaybackLookup.notFound();
                }
                String snap = isCdx ? parseWaybackCdx(resp.body()) : parseWaybackAvailability(resp.body());
                return snap != null ? WaybackLookup.found(snap) : WaybackLookup.notFound();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return WaybackLookup.rateLimited();
            } catch (Exception e) {
                if (attempt < 2) {
                    try {
                        Thread.sleep(1500L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return WaybackLookup.rateLimited();
                    }
                }
            }
        }
        return WaybackLookup.notFound();
    }

    private void paceWayback() {
        while (true) {
            long now = System.currentTimeMillis();
            long prevAllowed = nextWaybackAllowedMs.get();
            long scheduled = Math.max(now, prevAllowed);
            if (nextWaybackAllowedMs.compareAndSet(prevAllowed, scheduled + WAYBACK_GAP_MS)) {
                long wait = scheduled - now;
                if (wait > 0) {
                    try {
                        Thread.sleep(wait);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return;
            }
        }
    }

    /** Extracts a usable https snapshot URL from the availability API JSON, or null. */
    static String parseWaybackAvailability(String json) {
        if (json == null) {
            return null;
        }
        Matcher m = WAYBACK_CLOSEST.matcher(json);
        if (!m.find() || !WAYBACK_STATUS_200.matcher(json).find()) {
            return null;
        }
        String snap = m.group(1).replace("\\/", "/");
        if (snap.startsWith("http://")) {
            snap = "https://" + snap.substring("http://".length());
        }
        return snap.startsWith("https://web.archive.org/web/") ? snap : null;
    }

    /** Extracts a snapshot URL from CDX JSON (fl=timestamp,original), or null. */
    static String parseWaybackCdx(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        Matcher m = CDX_ROW.matcher(json);
        if (!m.find()) {
            return null;
        }
        String ts = m.group(1);
        String orig = m.group(2).replace("\\/", "/");
        return "https://web.archive.org/web/" + ts + "/" + orig;
    }

    /** Percent-encodes spaces and non-ASCII characters so Java's HttpClient accepts IRI links. */
    static URI toSafeAsciiUri(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return URI.create(new URI(trimmed).toASCIIString());
        } catch (Exception ignored) {
        }
        StringBuilder sb = new StringBuilder(trimmed.length() + 16);
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '"' || c == '<' || c == '>' || c == '\\'
                    || c == '^' || c == '`' || c == '{' || c == '|' || c == '}') {
                byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    sb.append(String.format("%%%02X", b & 0xFF));
                }
            } else {
                sb.append(c);
            }
        }
        try {
            return URI.create(sb.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Blocks probes against private, loopback, link-local, CGNAT, and ULA addresses. */
    static boolean isSafePublicHost(URI uri) {
        return OutboundUrlGuard.isSafePublicHost(uri, true);
    }
}

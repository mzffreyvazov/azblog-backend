package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.security.OutboundUrlGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP client wrapper enforcing per-hop SSRF validation, bounded stream reads,
 * capped {@code Retry-After} backoff, Archive.org circuit breaking, and clean shutdown.
 */
@Component
public class IngestionHttpClient implements AutoCloseable {

    public static final int MAX_REDIRECTS = 5;
    public static final long MAX_TEXT_BYTES = 5L * 1024L * 1024L;
    static final long DEFAULT_RETRY_DELAY_MS = 2000L;
    static final long MAX_RETRY_AFTER_MS = 15_000L;
    static final int ARCHIVE_FAILURE_THRESHOLD = 5;
    static final long ARCHIVE_COOLDOWN_MS = 60_000L;

    private static final Logger log = LoggerFactory.getLogger(IngestionHttpClient.class);
    private static final Pattern CHARSET_PATTERN = Pattern.compile("charset=([A-Za-z0-9_\\-]+)", Pattern.CASE_INSENSITIVE);
    private static final int STREAM_BUFFER_SIZE = 8192;

    @FunctionalInterface
    interface UriValidator {
        void validate(URI uri) throws IOException;
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final HttpClient httpClient;
    private final IngestionProperties properties;
    private final UriValidator uriValidator;
    private final Clock clock;
    private final Sleeper sleeper;
    private final AtomicInteger archiveConsecutiveFailures = new AtomicInteger(0);
    private final AtomicLong archiveCircuitOpenUntilMs = new AtomicLong(0L);

    @Autowired
    public IngestionHttpClient(IngestionProperties properties) {
        this(properties,
                HttpClient.newBuilder()
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .connectTimeout(Duration.ofSeconds(20))
                        .build(),
                OutboundUrlGuard::validateUri,
                Clock.systemUTC(),
                Thread::sleep);
    }

    IngestionHttpClient(IngestionProperties properties, HttpClient httpClient, UriValidator uriValidator) {
        this(properties, httpClient, uriValidator, Clock.systemUTC(), Thread::sleep);
    }

    IngestionHttpClient(IngestionProperties properties,
                        HttpClient httpClient,
                        UriValidator uriValidator,
                        Clock clock,
                        Sleeper sleeper) {
        this.properties = properties;
        this.httpClient = httpClient;
        this.uriValidator = uriValidator;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    @Override
    public void close() {
        httpClient.close();
    }

    public String fetchUtf8(String url) throws IOException, InterruptedException {
        return fetchUtf8(url, MAX_TEXT_BYTES);
    }

    String fetchUtf8(String url, long maxBytes) throws IOException, InterruptedException {
        DownloadedBytes downloaded = executeWithRedirects(
                url,
                maxBytes,
                properties.getHttpTimeoutSeconds(),
                "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7",
                false
        );
        Charset charset = detectCharset(Optional.ofNullable(downloaded.contentType())).orElse(StandardCharsets.UTF_8);
        return decodeBytes(downloaded.bytes(), charset);
    }

    public DownloadedBytes fetchBytes(String url, long maxBytes) throws IOException, InterruptedException {
        return fetchBytes(url, maxBytes, properties.getHttpTimeoutSeconds());
    }

    public DownloadedBytes fetchBytes(String url, long maxBytes, int timeoutSeconds) throws IOException, InterruptedException {
        DownloadedBytes downloaded = executeWithRedirects(
                url,
                maxBytes,
                timeoutSeconds,
                "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
                true
        );
        if (downloaded.bytes().length == 0) {
            throw new IOException("Empty response body from " + url);
        }
        return downloaded;
    }

    private DownloadedBytes executeWithRedirects(String url,
                                                   long maxBytes,
                                                   int timeoutSeconds,
                                                   String acceptHeader,
                                                   boolean rejectTextContentType) throws IOException, InterruptedException {
        if (maxBytes <= 0) {
            throw new IOException("Invalid maxBytes limit: " + maxBytes);
        }
        URI currentUri = createSafeUri(url);
        int boundedTimeout = Math.max(1, timeoutSeconds);

        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            uriValidator.validate(currentUri);
            boolean isArchiveHost = isArchiveHost(currentUri);
            if (isArchiveHost) {
                checkArchiveCircuitOpen(currentUri);
            }

            HttpRequest request = HttpRequest.newBuilder(currentUri)
                    .timeout(Duration.ofSeconds(boundedTimeout))
                    .header("User-Agent", properties.getUserAgent())
                    .header("Accept", acceptHeader)
                    .header("Accept-Language", "az,en-US;q=0.8,en;q=0.7")
                    .GET()
                    .build();

            HttpResponse<InputStream> response = sendHopWithRetry(request, currentUri.toString(), isArchiveHost);
            int status = response.statusCode();

            if (isRedirect(status)) {
                closeQuietly(response.body());
                if (hop == MAX_REDIRECTS) {
                    throw new IOException("Too many redirects (>" + MAX_REDIRECTS + ") fetching " + url);
                }
                String location = response.headers().firstValue("Location").orElse(null);
                if (location == null || location.isBlank()) {
                    throw new IOException("Redirect HTTP " + status + " missing Location header for " + currentUri);
                }
                currentUri = resolveRedirect(currentUri, location);
                continue;
            }

            if (status < 200 || status >= 300) {
                closeQuietly(response.body());
                throw new IOException("HTTP " + status + " fetching " + currentUri);
            }

            String contentType = response.headers().firstValue("Content-Type").orElse("").trim();
            if (rejectTextContentType) {
                String lowerCt = contentType.toLowerCase(Locale.ROOT);
                if (lowerCt.startsWith("text/html")
                        || lowerCt.startsWith("text/plain")
                        || lowerCt.startsWith("application/xml")
                        || lowerCt.startsWith("application/xhtml+xml")
                        || lowerCt.startsWith("application/json")) {
                    closeQuietly(response.body());
                    throw new IOException("Non-image Content-Type '" + contentType + "' from " + currentUri);
                }
            }

            OptionalLong contentLength = response.headers().firstValueAsLong("Content-Length");
            if (contentLength.isPresent() && contentLength.getAsLong() > maxBytes) {
                closeQuietly(response.body());
                throw new IOException("Response exceeds max size (" + contentLength.getAsLong() + " > " + maxBytes + ") from " + currentUri);
            }

            try (InputStream bodyStream = response.body()) {
                byte[] bytes = readBounded(bodyStream, maxBytes, currentUri.toString());
                return new DownloadedBytes(bytes, contentType);
            }
        }
        throw new IOException("Too many redirects (>" + MAX_REDIRECTS + ") fetching " + url);
    }

    static byte[] readBounded(InputStream in, long maxBytes, String url) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[STREAM_BUFFER_SIZE];
        long total = 0L;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Response exceeds max size (>" + maxBytes + " bytes) from " + url);
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    static long parseRetryAfterMillis(Optional<String> retryAfterHeader, long defaultMs, long maxMs, Clock clock) {
        if (retryAfterHeader == null || retryAfterHeader.isEmpty()) {
            return defaultMs;
        }
        String raw = retryAfterHeader.get().trim();
        if (raw.isEmpty()) {
            return defaultMs;
        }
        try {
            long seconds = Long.parseLong(raw);
            if (seconds <= 0) {
                return 0L;
            }
            long millis = seconds > maxMs / 1000L ? maxMs : seconds * 1000L;
            return Math.min(maxMs, millis);
        } catch (NumberFormatException ignored) {
        }
        try {
            ZonedDateTime target = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME);
            long diff = target.toInstant().toEpochMilli() - clock.millis();
            if (diff <= 0) {
                return 0L;
            }
            return Math.min(maxMs, diff);
        } catch (Exception ignored) {
            return defaultMs;
        }
    }

    private static boolean isArchiveHost(URI uri) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("archive.org") || host.endsWith(".archive.org");
    }

    private void checkArchiveCircuitOpen(URI uri) throws IOException {
        long openUntil = archiveCircuitOpenUntilMs.get();
        long now = clock.millis();
        if (openUntil > now) {
            throw new IOException("Archive.org circuit breaker open for "
                    + ((openUntil - now + 999) / 1000) + "s; skipping " + uri);
        }
    }

    private void recordArchiveSuccess() {
        archiveConsecutiveFailures.set(0);
        archiveCircuitOpenUntilMs.set(0L);
    }

    private void recordArchiveFailure() {
        int failures = archiveConsecutiveFailures.incrementAndGet();
        if (failures >= ARCHIVE_FAILURE_THRESHOLD) {
            long until = clock.millis() + ARCHIVE_COOLDOWN_MS;
            archiveCircuitOpenUntilMs.set(until);
            log.warn("Archive.org circuit breaker opened after {} consecutive upstream failures (cooldown {}s)",
                    failures, ARCHIVE_COOLDOWN_MS / 1000L);
        }
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private URI resolveRedirect(URI currentUri, String location) throws IOException {
        String trimmed = location.trim().replace(" ", "%20");
        try {
            URI resolved = currentUri.resolve(trimmed);
            if (!resolved.isAbsolute()) {
                throw new IOException("Relative redirect could not resolve to absolute URI: " + location);
            }
            return resolved;
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid redirect Location '" + location + "' from " + currentUri, e);
        }
    }

    private URI createSafeUri(String url) throws IOException {
        if (url == null || url.isBlank()) {
            throw new IOException("Invalid URI: " + url);
        }
        try {
            return URI.create(url.trim().replace(" ", "%20"));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid URI: " + url, e);
        }
    }

    public record DownloadedBytes(byte[] bytes, String contentType) {
    }

    private HttpResponse<InputStream> sendHopWithRetry(HttpRequest request,
                                                       String url,
                                                       boolean isArchiveHost) throws IOException, InterruptedException {
        IOException lastException = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if ((status == 429 || status == 503 || status == 504) && attempt < 2) {
                    long delayMs = parseRetryAfterMillis(
                            response.headers().firstValue("Retry-After"),
                            DEFAULT_RETRY_DELAY_MS,
                            MAX_RETRY_AFTER_MS,
                            clock);
                    closeQuietly(response.body());
                    log.warn("Received HTTP {} for {}, retrying after {}ms", status, url, delayMs);
                    if (delayMs > 0) {
                        sleeper.sleep(delayMs);
                    }
                    continue;
                }
                if (isArchiveHost) {
                    if (status == 503 || status == 504) {
                        recordArchiveFailure();
                    } else if (status != 429 && status < 500) {
                        recordArchiveSuccess();
                    }
                }
                return response;
            } catch (IOException e) {
                lastException = e;
                if (attempt < 2) {
                    log.warn("Transient error fetching {}: {}, retrying once", url, e.getMessage());
                    sleeper.sleep(1500L);
                } else if (isArchiveHost) {
                    recordArchiveFailure();
                }
            }
        }
        throw lastException != null ? lastException : new IOException("Failed to fetch " + url);
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private Optional<Charset> detectCharset(Optional<String> contentType) {
        if (contentType.isEmpty() || contentType.get().isBlank()) {
            return Optional.empty();
        }
        Matcher matcher = CHARSET_PATTERN.matcher(contentType.get());
        if (matcher.find()) {
            try {
                return Optional.of(Charset.forName(matcher.group(1).trim()));
            } catch (Exception ignored) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private String decodeBytes(byte[] bytes, Charset charset) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        int offset = 0;
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            offset = 3;
            charset = StandardCharsets.UTF_8;
        }
        return new String(bytes, offset, bytes.length - offset, charset);
    }
}

package com.azblog.azblog_backend.ingestion;

import com.azblog.azblog_backend.security.OutboundUrlGuard;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IngestionHttpClientTest {

    @Test
    void blocksDirectSsrfTargetsWithoutConnecting() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hit", ex -> {
            hits.incrementAndGet();
            byte[] ok = "ok".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, ok.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(ok);
            }
        });
        server.start();
        try {
            IngestionHttpClient client = new IngestionHttpClient(new IngestionProperties());
            int port = server.getAddress().getPort();

            assertThatThrownBy(() -> client.fetchUtf8("http://127.0.0.1:" + port + "/hit"))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Blocked outbound URL");
            assertThatThrownBy(() -> client.fetchBytes("http://169.254.169.254/latest/meta-data/", 1024))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Blocked outbound URL");
            assertThat(hits.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void validatesEveryRedirectHopAndEnforcesMaxFiveHops() throws Exception {
        AtomicInteger blockedHits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

        server.createContext("/to-metadata", ex -> {
            ex.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data/");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext("/to-secret", ex -> {
            ex.getResponseHeaders().add("Location", "/secret");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext("/secret", ex -> {
            blockedHits.incrementAndGet();
            byte[] body = "secret".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        for (int i = 1; i <= 6; i++) {
            final int hop = i;
            server.createContext("/hop-" + hop, ex -> {
                String next = hop == 6 ? "/ok" : "/hop-" + (hop + 1);
                ex.getResponseHeaders().add("Location", next);
                ex.sendResponseHeaders(302, -1);
                ex.close();
            });
        }
        server.createContext("/ok", ex -> {
            byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpClient rawNoRedirect = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            IngestionHttpClient.UriValidator hopValidator = uri -> {
                String path = uri.getPath();
                if (uri.getHost().equals("127.0.0.1") && uri.getPort() == port
                        && (path.startsWith("/to-") || path.startsWith("/hop-") || path.equals("/ok"))) {
                    return;
                }
                OutboundUrlGuard.validateUri(uri);
            };
            IngestionHttpClient client = new IngestionHttpClient(new IngestionProperties(), rawNoRedirect, hopValidator);

            assertThatThrownBy(() -> client.fetchUtf8("http://127.0.0.1:" + port + "/to-metadata"))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Blocked outbound URL");

            assertThatThrownBy(() -> client.fetchUtf8("http://127.0.0.1:" + port + "/to-secret"))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Blocked outbound URL");
            assertThat(blockedHits.get()).isZero();

            // 5 hops (/hop-2 -> hop-3 -> hop-4 -> hop-5 -> hop-6 -> /ok) succeeds
            assertThat(client.fetchUtf8("http://127.0.0.1:" + port + "/hop-2")).isEqualTo("hello");

            // 6 hops (/hop-1 -> ... -> /ok) exceeds max 5 redirects
            assertThatThrownBy(() -> client.fetchUtf8("http://127.0.0.1:" + port + "/hop-1"))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("Too many redirects");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void enforcesBoundedStreamCapsOnFetchBytesAndFetchUtf8() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

        server.createContext("/chunked-large-image", ex -> {
            ex.getResponseHeaders().add("Content-Type", "image/png");
            // 0 length => chunked transfer encoding without Content-Length header
            ex.sendResponseHeaders(200, 0);
            byte[] chunk = new byte[4096];
            try (OutputStream os = ex.getResponseBody()) {
                for (int i = 0; i < 8; i++) {
                    os.write(chunk);
                    os.flush();
                }
            } catch (IOException ignored) {
                // Client aborts stream early once maxBytes is exceeded
            }
        });
        server.createContext("/declared-large-image", ex -> {
            byte[] payload = new byte[8192];
            ex.getResponseHeaders().add("Content-Type", "image/jpeg");
            ex.sendResponseHeaders(200, payload.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(payload);
            } catch (IOException ignored) {
            }
        });
        server.createContext("/large-text", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, 0);
            byte[] chunk = "a".repeat(2048).getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = ex.getResponseBody()) {
                for (int i = 0; i < 4; i++) {
                    os.write(chunk);
                    os.flush();
                }
            } catch (IOException ignored) {
            }
        });

        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpClient rawNoRedirect = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            IngestionHttpClient client = new IngestionHttpClient(new IngestionProperties(), rawNoRedirect, uri -> {});

            assertThatThrownBy(() -> client.fetchBytes("http://127.0.0.1:" + port + "/chunked-large-image", 8192))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("exceeds max size");

            assertThatThrownBy(() -> client.fetchBytes("http://127.0.0.1:" + port + "/declared-large-image", 4096))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("exceeds max size");

            assertThatThrownBy(() -> client.fetchUtf8("http://127.0.0.1:" + port + "/large-text", 2048))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("exceeds max size");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void respectsCappedRetryAfterHeaderAndTripsArchiveCircuitBreaker() throws Exception {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-17T12:00:00Z"), ZoneOffset.UTC);
        assertThat(IngestionHttpClient.parseRetryAfterMillis(Optional.of("3"), 2000L, 15_000L, fixedClock))
                .isEqualTo(3000L);
        assertThat(IngestionHttpClient.parseRetryAfterMillis(Optional.of("120"), 2000L, 15_000L, fixedClock))
                .isEqualTo(15_000L);
        assertThat(IngestionHttpClient.parseRetryAfterMillis(Optional.of("Thu, 17 Dec 2026 12:00:05 GMT"), 2000L, 15_000L, fixedClock))
                .isEqualTo(5000L);

        AtomicInteger serverHits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/archive-503", ex -> {
            int n = serverHits.incrementAndGet();
            if (n == 1) {
                ex.getResponseHeaders().add("Retry-After", "4");
                ex.sendResponseHeaders(429, -1);
            } else {
                ex.sendResponseHeaders(503, -1);
            }
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpClient rawNoRedirect = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            List<Long> sleepDurations = new ArrayList<>();
            IngestionHttpClient client = new IngestionHttpClient(
                    new IngestionProperties(),
                    rawNoRedirect,
                    uri -> {},
                    fixedClock,
                    sleepDurations::add
            );

            // Rewrite host to web.archive.org for circuit-breaker testing via custom validator?
            // Use HttpClient/URI directly against 127.0.0.1 for Retry-After first:
            assertThatThrownBy(() -> client.fetchUtf8("http://127.0.0.1:" + port + "/archive-503"))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("HTTP 503");
            assertThat(sleepDurations).containsExactly(4000L);
            client.close();
        } finally {
            server.stop(0);
        }

        // Verify Archive.org circuit breaker trips after 5 consecutive 503s and fails fast on 6th call
        AtomicInteger archiveCalls = new AtomicInteger();
        HttpClient mockHttpClient = org.mockito.Mockito.mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        java.net.http.HttpResponse<java.io.InputStream> resp503 = org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        org.mockito.Mockito.when(resp503.statusCode()).thenReturn(503);
        org.mockito.Mockito.when(resp503.headers()).thenReturn(java.net.http.HttpHeaders.of(java.util.Map.of(), (a, b) -> true));
        org.mockito.Mockito.when(resp503.body()).thenAnswer(inv -> java.io.InputStream.nullInputStream());
        org.mockito.Mockito.when(mockHttpClient.send(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.<java.net.http.HttpResponse.BodyHandler<java.io.InputStream>>any()))
                .thenAnswer(inv -> {
                    archiveCalls.incrementAndGet();
                    return resp503;
                });

        try (IngestionHttpClient archiveClient = new IngestionHttpClient(
                new IngestionProperties(), mockHttpClient, uri -> {}, fixedClock, ms -> {})) {
            for (int i = 0; i < IngestionHttpClient.ARCHIVE_FAILURE_THRESHOLD; i++) {
                assertThatThrownBy(() -> archiveClient.fetchUtf8("https://web.archive.org/cdx/search/cdx?url=example.az"))
                        .isInstanceOf(IOException.class)
                        .hasMessageContaining("HTTP 503");
            }
            int callsAtTrip = archiveCalls.get();
            assertThatThrownBy(() -> archiveClient.fetchUtf8("https://web.archive.org/cdx/search/cdx?url=example.az"))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("circuit breaker open");
            assertThat(archiveCalls.get()).isEqualTo(callsAtTrip);
        }
    }
}

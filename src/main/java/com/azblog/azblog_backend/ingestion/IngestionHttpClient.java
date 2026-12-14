package com.azblog.azblog_backend.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP client wrapper enforcing redirects, standard User-Agent, UTF-8 decoding, and polite retry.
 */
@Component
public class IngestionHttpClient {

    private static final Logger log = LoggerFactory.getLogger(IngestionHttpClient.class);
    private static final Pattern CHARSET_PATTERN = Pattern.compile("charset=([A-Za-z0-9_\\-]+)", Pattern.CASE_INSENSITIVE);

    private final HttpClient httpClient;
    private final IngestionProperties properties;

    public IngestionHttpClient(IngestionProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    public String fetchUtf8(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(properties.getHttpTimeoutSeconds()))
                .header("User-Agent", properties.getUserAgent())
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7")
                .header("Accept-Language", "az,en-US;q=0.8,en;q=0.7")
                .GET()
                .build();

        HttpResponse<byte[]> response = sendWithRetry(request, url);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode() + " fetching " + url);
        }

        byte[] body = response.body();
        Charset charset = detectCharset(response.headers().firstValue("Content-Type")).orElse(StandardCharsets.UTF_8);
        return decodeBytes(body, charset);
    }

    private HttpResponse<byte[]> sendWithRetry(HttpRequest request, String url) throws IOException, InterruptedException {
        IOException lastException = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if ((status == 429 || status == 503 || status == 504) && attempt < 2) {
                    log.warn("Received HTTP {} for {}, retrying after brief pause", status, url);
                    Thread.sleep(2000L);
                    continue;
                }
                return response;
            } catch (IOException e) {
                lastException = e;
                if (attempt < 2) {
                    log.warn("Transient error fetching {}: {}, retrying once", url, e.getMessage());
                    Thread.sleep(1500L);
                }
            }
        }
        throw lastException != null ? lastException : new IOException("Failed to fetch " + url);
    }

    private Optional<Charset> detectCharset(Optional<String> contentType) {
        if (contentType.isEmpty()) {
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

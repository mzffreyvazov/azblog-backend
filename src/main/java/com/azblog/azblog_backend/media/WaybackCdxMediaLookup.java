package com.azblog.azblog_backend.media;

import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Queries the Wayback Machine CDX API for archived image captures matching a broken URL,
 * ranking full-resolution captures ahead of small WordPress thumbnails.
 */
@Component
public class WaybackCdxMediaLookup {

    private static final Logger log = LoggerFactory.getLogger(WaybackCdxMediaLookup.class);
    private static final int MAX_CDX_IMAGE_FALLBACKS = 3;
    private static final Pattern SMALL_WP_RESIZE = Pattern.compile(
            "(?:-\\d+x\\d+\\.|[?&]w=\\d{1,3}(?:&|$)|[?&]fit=\\d{1,3}%2C)",
            Pattern.CASE_INSENSITIVE
    );

    private final IngestionHttpClient httpClient;
    private final MediaProperties mediaProperties;
    private final ObjectMapper objectMapper;

    public WaybackCdxMediaLookup(IngestionHttpClient httpClient,
                                 MediaProperties mediaProperties,
                                 ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.mediaProperties = mediaProperties;
        this.objectMapper = objectMapper;
    }

    public List<String> lookupImageCandidates(String originalUrl) {
        String unwrapped = WaybackUrlResolver.unwrapPhotonProxy(originalUrl);
        String baseWithoutQuery = WaybackUrlResolver.stripQueryString(unwrapped);
        if (baseWithoutQuery == null || baseWithoutQuery.isBlank()) {
            return List.of();
        }
        String queryUrl = "https://web.archive.org/cdx/search/cdx?url="
                + URLEncoder.encode(baseWithoutQuery + "*", StandardCharsets.UTF_8)
                + "&output=json&fl=timestamp,original"
                + "&filter=statuscode:200"
                + "&filter=" + URLEncoder.encode("mimetype:image/.*", StandardCharsets.UTF_8)
                + "&collapse=digest&limit=15";
        try {
            long delay = Math.max(350L, mediaProperties.getWaybackMediaDelayMs());
            Thread.sleep(delay);
            String body = httpClient.fetchUtf8(queryUrl);
            if (body == null || !body.stripLeading().startsWith("[")) {
                return List.of();
            }
            JsonNode root = objectMapper.readTree(body);
            if (!root.isArray() || root.size() <= 1) {
                return List.of();
            }

            List<CdxImageCapture> captures = new ArrayList<>();
            for (int i = 1; i < root.size(); i++) {
                JsonNode row = root.get(i);
                if (!row.isArray() || row.size() < 2) {
                    continue;
                }
                String ts = row.get(0).asString("");
                String orig = row.get(1).asString("");
                if (ts.isBlank() || orig.isBlank()) {
                    continue;
                }
                captures.add(new CdxImageCapture(ts, orig));
            }

            captures.sort(Comparator
                    .comparing((CdxImageCapture c) -> SMALL_WP_RESIZE.matcher(c.originalUrl()).find() ? 1 : 0)
                    .thenComparing(Comparator.comparing(CdxImageCapture::timestamp).reversed()));

            Set<String> wbUrls = new LinkedHashSet<>();
            for (CdxImageCapture capture : captures) {
                String wbUrl = WaybackUrlResolver.toWaybackImageUrl(capture.originalUrl(), capture.timestamp());
                if (wbUrl != null) {
                    wbUrls.add(wbUrl);
                }
                if (wbUrls.size() >= MAX_CDX_IMAGE_FALLBACKS) {
                    break;
                }
            }
            return new ArrayList<>(wbUrls);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.debug("CDX image lookup failed for {}: {}", baseWithoutQuery, e.getMessage());
            return List.of();
        }
    }

    private record CdxImageCapture(String timestamp, String originalUrl) {
    }
}

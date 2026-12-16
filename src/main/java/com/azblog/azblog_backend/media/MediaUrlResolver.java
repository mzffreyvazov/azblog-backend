package com.azblog.azblog_backend.media;

import org.springframework.stereotype.Component;

import java.net.URI;

/**
 * Resolves {@code /media/<sha256>.<ext>} paths directly to cached S3 presigned URLs
 * inside rendered HTML and API responses when S3 storage is active, eliminating the
 * extra HTTP 302 round-trip through the application server.
 */
@Component("mediaUrls")
public class MediaUrlResolver {

    private static final String MEDIA_PREFIX = "/media/";

    private final MediaStorage mediaStorage;

    public MediaUrlResolver(MediaStorage mediaStorage) {
        this.mediaStorage = mediaStorage;
    }

    public String resolve(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        String trimmed = url.trim();
        if (!trimmed.startsWith(MEDIA_PREFIX)) {
            return url;
        }
        String storageKey = trimmed.substring(MEDIA_PREFIX.length());
        return mediaStorage.resolveDirectUrl(storageKey)
                .map(URI::toString)
                .orElse(url);
    }

    public String getRemoteOrigin() {
        return mediaStorage.remoteOrigin().orElse(null);
    }
}

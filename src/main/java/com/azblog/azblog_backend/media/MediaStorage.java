package com.azblog.azblog_backend.media;

import org.springframework.core.io.Resource;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Optional;

public interface MediaStorage {

    String store(String sha256, String extension, byte[] bytes) throws IOException;

    Optional<Resource> loadResource(String storageKey);

    /**
     * Optional direct download URL (e.g. presigned S3 URL) so the browser fetches
     * media directly from object storage instead of proxying bytes through the app dyno.
     */
    default Optional<URI> resolveDirectUrl(String storageKey) {
        return Optional.empty();
    }

    /**
     * Optional remote origin (e.g. {@code https://bucket.s3.us-east-1.amazonaws.com})
     * used for {@code <link rel="preconnect">} in HTML heads.
     */
    default Optional<String> remoteOrigin() {
        return Optional.empty();
    }

    default Optional<Path> resolvePath(String storageKey) {
        return Optional.empty();
    }

    boolean exists(String storageKey);
}

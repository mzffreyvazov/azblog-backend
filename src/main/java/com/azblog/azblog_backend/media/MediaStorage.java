package com.azblog.azblog_backend.media;

import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

public interface MediaStorage {

    String store(String sha256, String extension, byte[] bytes) throws IOException;

    Optional<Resource> loadResource(String storageKey);

    default Optional<Path> resolvePath(String storageKey) {
        return Optional.empty();
    }

    boolean exists(String storageKey);
}

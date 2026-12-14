package com.azblog.azblog_backend.media;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

public interface MediaStorage {

    String store(String sha256, String extension, byte[] bytes) throws IOException;

    Optional<Path> resolvePath(String storageKey);

    boolean exists(String storageKey);
}

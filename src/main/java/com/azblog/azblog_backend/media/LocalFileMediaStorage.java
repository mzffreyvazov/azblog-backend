package com.azblog.azblog_backend.media;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.regex.Pattern;

public class LocalFileMediaStorage implements MediaStorage {

    private static final Pattern SAFE_STORAGE_KEY =
            Pattern.compile("^[a-f0-9]{64}\\.(jpg|jpeg|png|gif|webp|avif)$");

    private final Path rootDir;

    public LocalFileMediaStorage(MediaProperties properties) {
        this.rootDir = Path.of(properties.getStorageDir()).toAbsolutePath().normalize();
    }

    @Override
    public String store(String sha256, String extension, byte[] bytes) throws IOException {
        String storageKey = sha256 + "." + extension;
        if (!SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            throw new IllegalArgumentException("Invalid storage key: " + storageKey);
        }
        Path target = rootDir.resolve(storageKey).normalize();
        if (!target.startsWith(rootDir)) {
            throw new IllegalArgumentException("Path traversal detected for " + storageKey);
        }
        synchronized (this) {
            Files.createDirectories(rootDir);
            if (Files.isRegularFile(target)) {
                return storageKey;
            }

            Path tempFile = Files.createTempFile(rootDir, "media-", ".tmp");
            try {
                Files.write(tempFile, bytes);
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tempFile);
            }
            return storageKey;
        }
    }

    @Override
    public Optional<Resource> loadResource(String storageKey) {
        return resolvePath(storageKey).map(FileSystemResource::new);
    }

    @Override
    public Optional<Path> resolvePath(String storageKey) {
        if (storageKey == null || !SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            return Optional.empty();
        }
        Path target = rootDir.resolve(storageKey).normalize();
        if (!target.startsWith(rootDir) || !Files.isRegularFile(target)) {
            return Optional.empty();
        }
        return Optional.of(target);
    }

    @Override
    public boolean exists(String storageKey) {
        return resolvePath(storageKey).isPresent();
    }
}

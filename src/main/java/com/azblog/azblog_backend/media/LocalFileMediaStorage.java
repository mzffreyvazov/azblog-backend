package com.azblog.azblog_backend.media;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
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
        Files.createDirectories(rootDir);
        if (Files.isRegularFile(target)) {
            return storageKey;
        }

        Path tempFile = Files.createTempFile(rootDir, "media-", ".tmp");
        try {
            Files.write(tempFile, bytes);
            moveAtomicallyWithFallback(tempFile, target, bytes.length);
        } finally {
            Files.deleteIfExists(tempFile);
        }
        return storageKey;
    }

    private void moveAtomicallyWithFallback(Path tempFile, Path target, int expectedLength) throws IOException {
        try {
            Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            try {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (FileSystemException race) {
                if (!isMatchingExistingFile(target, expectedLength)) {
                    throw race;
                }
            }
        } catch (FileAlreadyExistsException e) {
            if (!isMatchingExistingFile(target, expectedLength)) {
                throw e;
            }
        } catch (FileSystemException race) {
            // On Windows NTFS, concurrent atomic renames onto the same target can surface as AccessDeniedException.
            if (!isMatchingExistingFile(target, expectedLength)) {
                try {
                    Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException fallbackEx) {
                    if (!isMatchingExistingFile(target, expectedLength)) {
                        throw fallbackEx;
                    }
                }
            }
        }
    }

    private boolean isMatchingExistingFile(Path target, int expectedLength) {
        try {
            return Files.isRegularFile(target) && Files.size(target) == expectedLength;
        } catch (IOException ignored) {
            return false;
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

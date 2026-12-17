package com.azblog.azblog_backend.media;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class LocalFileMediaStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void concurrentLockFreeStoresWriteAtomicallyWithoutTmpLeftovers() throws Exception {
        MediaProperties props = new MediaProperties();
        props.setStorageDir(tempDir.toString());
        LocalFileMediaStorage storage = new LocalFileMediaStorage(props);

        byte[] sharedPayload = "shared-image-bytes-payload".getBytes(StandardCharsets.UTF_8);
        String sharedHash = sha256(sharedPayload);

        int threads = 16;
        CountDownLatch startGate = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Callable<Void>> tasks = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                tasks.add(() -> {
                    assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
                    String sharedKey = storage.store(sharedHash, "png", sharedPayload);
                    assertThat(sharedKey).isEqualTo(sharedHash + ".png");

                    byte[] uniquePayload = ("unique-image-" + idx).getBytes(StandardCharsets.UTF_8);
                    String uniqueHash = sha256(uniquePayload);
                    String uniqueKey = storage.store(uniqueHash, "jpg", uniquePayload);
                    assertThat(uniqueKey).isEqualTo(uniqueHash + ".jpg");
                    assertThat(Files.readAllBytes(storage.resolvePath(uniqueKey).orElseThrow()))
                            .isEqualTo(uniquePayload);
                    return null;
                });
            }
            startGate.countDown();
            for (Future<Void> future : pool.invokeAll(tasks)) {
                future.get();
            }
        }

        assertThat(Files.readAllBytes(storage.resolvePath(sharedHash + ".png").orElseThrow()))
                .isEqualTo(sharedPayload);

        try (Stream<Path> files = Files.list(tempDir)) {
            List<Path> remaining = files.toList();
            assertThat(remaining).hasSize(1 + threads);
            assertThat(remaining).noneMatch(p -> p.getFileName().toString().endsWith(".tmp"));
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}

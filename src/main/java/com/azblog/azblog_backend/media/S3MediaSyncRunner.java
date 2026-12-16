package com.azblog.azblog_backend.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * One-shot CLI utility to upload existing local ./data/media files to S3/Bucketeer.
 * Run with:
 *   .\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--azblog.media.sync-local-to-s3=true --spring.main.web-application-type=none"
 */
@Component
@ConditionalOnProperty(name = "azblog.media.sync-local-to-s3", havingValue = "true")
public class S3MediaSyncRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(S3MediaSyncRunner.class);

    private final MediaStorage mediaStorage;
    private final MediaProperties properties;
    private final ConfigurableApplicationContext context;

    public S3MediaSyncRunner(MediaStorage mediaStorage,
                             MediaProperties properties,
                             ConfigurableApplicationContext context) {
        this.mediaStorage = mediaStorage;
        this.properties = properties;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!(mediaStorage instanceof S3MediaStorage s3Storage)) {
            log.error("Cannot sync local media to S3: BUCKETEER_BUCKET_NAME / azblog.media.s3.bucket is not configured.");
            exit(1);
            return;
        }

        Path rootDir = Path.of(properties.getStorageDir()).toAbsolutePath().normalize();
        if (!Files.isDirectory(rootDir)) {
            log.error("Local media directory does not exist: {}", rootDir);
            exit(1);
            return;
        }

        List<Path> files;
        try (Stream<Path> stream = Files.list(rootDir)) {
            files = stream.filter(Files::isRegularFile).toList();
        }

        log.info("Starting local-to-S3 media sync from '{}' ({} files found)...", rootDir, files.size());

        AtomicInteger uploaded = new AtomicInteger();
        AtomicInteger skipped = new AtomicInteger();
        AtomicInteger ignored = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<? extends Future<?>> futures = files.stream()
                    .map(path -> pool.submit(() -> uploadFile(s3Storage, path, uploaded, skipped, ignored, failed)))
                    .toList();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdown();
        }

        log.info("Local-to-S3 media sync finished: uploaded={}, skipped={}, ignored={}, failed={}",
                uploaded.get(), skipped.get(), ignored.get(), failed.get());
        exit(failed.get() == 0 ? 0 : 1);
    }

    private void uploadFile(S3MediaStorage s3Storage,
                            Path path,
                            AtomicInteger uploaded,
                            AtomicInteger skipped,
                            AtomicInteger ignored,
                            AtomicInteger failed) {
        String filename = path.getFileName().toString();
        if (!S3MediaStorage.SAFE_STORAGE_KEY.matcher(filename).matches()) {
            ignored.incrementAndGet();
            return;
        }
        int dot = filename.lastIndexOf('.');
        String sha256 = filename.substring(0, dot);
        String ext = filename.substring(dot + 1);
        try {
            if (s3Storage.exists(filename)) {
                int count = skipped.incrementAndGet();
                if (count % 250 == 0) {
                    log.info("Sync progress: uploaded={}, skipped={}, failed={}", uploaded.get(), count, failed.get());
                }
                return;
            }
            byte[] bytes = Files.readAllBytes(path);
            s3Storage.store(sha256, ext, bytes);
            int count = uploaded.incrementAndGet();
            if (count % 100 == 0) {
                log.info("Sync progress: uploaded={}, skipped={}, failed={}", count, skipped.get(), failed.get());
            }
        } catch (IOException | RuntimeException e) {
            failed.incrementAndGet();
            log.error("Failed to upload {}: {}", filename, e.getMessage());
        }
    }

    private void exit(int code) {
        int exitCode = SpringApplication.exit(context, () -> code);
        if (code != 0) {
            System.exit(exitCode);
        }
    }
}

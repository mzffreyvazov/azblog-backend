package com.azblog.azblog_backend.media;

import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * S3-compatible media storage (Heroku Bucketeer / AWS S3 / Cloudflare R2).
 */
public class S3MediaStorage implements MediaStorage, AutoCloseable {

    static final Pattern SAFE_STORAGE_KEY =
            Pattern.compile("^[a-f0-9]{64}\\.(jpg|jpeg|png|gif|webp|avif)$");

    private static final String IMMUTABLE_CACHE_CONTROL = "public, max-age=31536000, immutable";
    private static final Duration PRESIGN_DURATION = Duration.ofDays(7);
    private static final long CACHE_TTL_MILLIS = Duration.ofDays(6).toMillis();
    private static final int MAX_PRESIGN_CACHE_SIZE = 10_000;
    private static final String PROBE_KEY = "0".repeat(64) + ".jpg";

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final String bucket;
    private final String keyPrefix;
    private final Clock clock;
    private final ConcurrentHashMap<String, CachedUrl> presignCache = new ConcurrentHashMap<>();
    private volatile String cachedRemoteOrigin;

    public S3MediaStorage(S3Client s3Client, String bucket, String keyPrefix) {
        this(s3Client, null, bucket, keyPrefix, Clock.systemUTC());
    }

    public S3MediaStorage(S3Client s3Client, S3Presigner s3Presigner, String bucket, String keyPrefix) {
        this(s3Client, s3Presigner, bucket, keyPrefix, Clock.systemUTC());
    }

    S3MediaStorage(S3Client s3Client, S3Presigner s3Presigner, String bucket, String keyPrefix, Clock clock) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
        this.bucket = bucket;
        this.keyPrefix = normalizePrefix(keyPrefix);
        this.clock = clock;
    }

    @Override
    public String store(String sha256, String extension, byte[] bytes) throws IOException {
        String storageKey = sha256 + "." + extension;
        if (!SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            throw new IllegalArgumentException("Invalid storage key: " + storageKey);
        }
        if (exists(storageKey)) {
            return storageKey;
        }
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(toObjectKey(storageKey))
                .contentType(resolveContentType(extension))
                .cacheControl(IMMUTABLE_CACHE_CONTROL)
                .contentLength((long) bytes.length)
                .build();
        s3Client.putObject(request, RequestBody.fromBytes(bytes));
        return storageKey;
    }

    @Override
    public Optional<URI> resolveDirectUrl(String storageKey) {
        if (s3Presigner == null || storageKey == null || !SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            return Optional.empty();
        }
        long now = clock.millis();
        CachedUrl existing = presignCache.get(storageKey);
        if (existing != null && existing.expiresAtMillis() > now) {
            return Optional.of(existing.uri());
        }

        if (presignCache.size() >= MAX_PRESIGN_CACHE_SIZE) {
            presignCache.entrySet().removeIf(e -> e.getValue().expiresAtMillis() <= now);
            if (presignCache.size() >= MAX_PRESIGN_CACHE_SIZE) {
                presignCache.clear();
            }
        }

        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(PRESIGN_DURATION)
                .getObjectRequest(GetObjectRequest.builder()
                        .bucket(bucket)
                        .key(toObjectKey(storageKey))
                        .build())
                .build();
        try {
            URI signed = s3Presigner.presignGetObject(presignRequest).url().toURI();
            presignCache.put(storageKey, new CachedUrl(signed, now + CACHE_TTL_MILLIS));
            return Optional.of(signed);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<String> remoteOrigin() {
        if (s3Presigner == null) {
            return Optional.empty();
        }
        String origin = cachedRemoteOrigin;
        if (origin != null) {
            return origin.isEmpty() ? Optional.empty() : Optional.of(origin);
        }
        Optional<URI> sample = resolveDirectUrl(PROBE_KEY);
        if (sample.isPresent() && sample.get().getScheme() != null && sample.get().getAuthority() != null) {
            String computed = sample.get().getScheme() + "://" + sample.get().getAuthority();
            cachedRemoteOrigin = computed;
            return Optional.of(computed);
        }
        cachedRemoteOrigin = "";
        return Optional.empty();
    }

    @Override
    public Optional<Resource> loadResource(String storageKey) {
        if (storageKey == null || !SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            return Optional.empty();
        }
        try {
            ResponseInputStream<GetObjectResponse> stream = s3Client.getObject(
                    GetObjectRequest.builder()
                            .bucket(bucket)
                            .key(toObjectKey(storageKey))
                            .build()
            );
            Long contentLength = stream.response() != null ? stream.response().contentLength() : null;
            return Optional.of(new S3StreamResource(stream, storageKey, contentLength));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public boolean exists(String storageKey) {
        if (storageKey == null || !SAFE_STORAGE_KEY.matcher(storageKey).matches()) {
            return false;
        }
        try {
            s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(toObjectKey(storageKey))
                    .build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    public String toObjectKey(String storageKey) {
        return keyPrefix + storageKey;
    }

    @Override
    public void close() {
        if (s3Presigner != null) {
            s3Presigner.close();
        }
        s3Client.close();
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return "";
        }
        String trimmed = prefix.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed.isEmpty() || trimmed.endsWith("/") ? trimmed : trimmed + "/";
    }

    private static String resolveContentType(String extension) {
        return switch (extension.toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "avif" -> "image/avif";
            default -> "application/octet-stream";
        };
    }

    private static final class S3StreamResource extends InputStreamResource {
        private final String filename;
        private final Long contentLength;

        private S3StreamResource(ResponseInputStream<GetObjectResponse> stream, String filename, Long contentLength) {
            super(stream, "S3 media " + filename);
            this.filename = filename;
            this.contentLength = contentLength;
        }

        @Override
        public String getFilename() {
            return filename;
        }

        @Override
        public long contentLength() throws IOException {
            return contentLength != null ? contentLength : super.contentLength();
        }
    }

    private record CachedUrl(URI uri, long expiresAtMillis) {
    }
}

package com.azblog.azblog_backend.media;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.UrlNormalizer;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.Link;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.ast.NodeVisitor;
import com.vladsch.flexmark.util.ast.VisitHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

/**
 * Downloads, validates, deduplicates, and caches cover and in-post images locally
 * under {@code /media/{sha256}.{ext}}, rewriting stored URLs so posts never rely on fragile hotlinks.
 */
@Service
public class MediaPreservationService {

    private static final Logger log = LoggerFactory.getLogger(MediaPreservationService.class);
    private static final int MIN_IMAGE_BYTES = 150;
    private static final int MAX_CDX_IMAGE_FALLBACKS = 3;
    private static final Pattern MULTI_NEWLINES = Pattern.compile("\\n{3,}");
    private static final Pattern SMALL_WP_RESIZE = Pattern.compile("(?:-\\d+x\\d+\\.|[?&]w=\\d{1,3}(?:&|$)|[?&]fit=\\d{1,3}%2C)", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter WAYBACK_TS_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final MediaAssetRepository mediaAssetRepository;
    private final MediaStorage mediaStorage;
    private final IngestionHttpClient httpClient;
    private final MediaProperties mediaProperties;
    private final ContentExtractor contentExtractor;
    private final PostRepository postRepository;
    private final ArchivedBodyRepository archivedBodyRepository;
    private final ObjectMapper objectMapper;
    private final Parser markdownParser;

    public MediaPreservationService(MediaAssetRepository mediaAssetRepository,
                                    MediaStorage mediaStorage,
                                    IngestionHttpClient httpClient,
                                    MediaProperties mediaProperties,
                                    ContentExtractor contentExtractor,
                                    PostRepository postRepository,
                                    ArchivedBodyRepository archivedBodyRepository,
                                    ObjectMapper objectMapper) {
        this.mediaAssetRepository = mediaAssetRepository;
        this.mediaStorage = mediaStorage;
        this.httpClient = httpClient;
        this.mediaProperties = mediaProperties;
        this.contentExtractor = contentExtractor;
        this.postRepository = postRepository;
        this.archivedBodyRepository = archivedBodyRepository;
        this.objectMapper = objectMapper;
        this.markdownParser = Parser.builder().build();
    }

    public PreservationResult preserveMediaForPost(Post post, ArchivedBody archivedBody) {
        return preserveMediaForPost(post, archivedBody, false);
    }

    public PreservationResult preserveMediaForPost(Post post, ArchivedBody archivedBody, boolean retryFailed) {
        if (post == null || post.getId() == null) {
            return new PreservationResult(0, 0);
        }

        int storedCount = 0;
        int failedCount = 0;
        Map<String, MediaAsset> resolvedByRawUrl = new LinkedHashMap<>();

        String markdown = (archivedBody != null && archivedBody.getBodyMarkdown() != null)
                ? archivedBody.getBodyMarkdown()
                : "";
        List<MarkdownImageRef> refs = !markdown.isBlank() ? collectMarkdownImages(markdown) : List.of();
        String currentCover = post.getCoverImageUrl();

        if (!isArchivedFirst(post, archivedBody)) {
            Map<String, Boolean> uniqueUrls = new LinkedHashMap<>();
            for (MarkdownImageRef ref : refs) {
                String rawUrl = ref.url();
                if (!rawUrl.startsWith("/media/") && !contentExtractor.isInlineBase64ImageUri(rawUrl)) {
                    String cleanOriginal = WaybackUrlResolver.stripWaybackPrefix(rawUrl);
                    if (contentExtractor.isUsableImageUrl(cleanOriginal)) {
                        uniqueUrls.putIfAbsent(cleanOriginal, false);
                    }
                }
            }
            if (currentCover != null && !currentCover.isBlank() && !currentCover.startsWith("/media/")) {
                String cleanCover = WaybackUrlResolver.stripWaybackPrefix(currentCover);
                if (contentExtractor.isUsableImageUrl(cleanCover)) {
                    uniqueUrls.put(cleanCover, true);
                }
            }

            if (uniqueUrls.size() >= 2) {
                int poolSize = Math.min(mediaProperties.getLiveConcurrency(), uniqueUrls.size());
                try (ExecutorService pool = Executors.newFixedThreadPool(poolSize)) {
                    List<Callable<Map.Entry<String, MediaAsset>>> tasks = new ArrayList<>(uniqueUrls.size());
                    for (Map.Entry<String, Boolean> entry : uniqueUrls.entrySet()) {
                        tasks.add(() -> Map.entry(
                                entry.getKey(),
                                resolveOrDownload(post, archivedBody, entry.getKey(), entry.getValue(), retryFailed)
                        ));
                    }
                    List<Future<Map.Entry<String, MediaAsset>>> futures = pool.invokeAll(tasks);
                    for (Future<Map.Entry<String, MediaAsset>> future : futures) {
                        Map.Entry<String, MediaAsset> resolved = future.get();
                        resolvedByRawUrl.put(resolved.getKey(), resolved.getValue());
                        if (resolved.getValue().getStatus() == MediaStatus.STORED) {
                            storedCount++;
                        } else if (resolved.getValue().getStatus() == MediaStatus.FAILED) {
                            failedCount++;
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while downloading images for post " + post.getId(), e);
                } catch (ExecutionException e) {
                    log.warn("Parallel image download failed for post {}: {}", post.getId(), e.getMessage());
                }
            }
        }

        String firstLocalBodyUrl = null;
        MediaAsset firstStoredBodyAsset = null;
        if (archivedBody != null && !markdown.isBlank()) {
            List<SpanReplacement> replacements = new ArrayList<>();

            for (MarkdownImageRef ref : refs) {
                String rawUrl = ref.url();
                if (rawUrl.startsWith("/media/")) {
                    if (firstLocalBodyUrl == null) {
                        firstLocalBodyUrl = rawUrl;
                    }
                    continue;
                }
                if (contentExtractor.isInlineBase64ImageUri(rawUrl)) {
                    MediaAsset inlineAsset = storeInlineDataImage(post, rawUrl, false);
                    if (inlineAsset != null
                            && inlineAsset.getStatus() == MediaStatus.STORED
                            && inlineAsset.getStorageKey() != null) {
                        if (resolvedByRawUrl.putIfAbsent(inlineAsset.getOriginalUrl(), inlineAsset) == null) {
                            storedCount++;
                        }
                        String localUrl = "/media/" + inlineAsset.getStorageKey();
                        if (firstLocalBodyUrl == null) {
                            firstLocalBodyUrl = localUrl;
                            firstStoredBodyAsset = inlineAsset;
                        }
                        replacements.add(new SpanReplacement(ref.urlStart(), ref.urlEnd(), localUrl));
                    } else {
                        failedCount++;
                        replacements.add(new SpanReplacement(ref.removeStart(), ref.removeEnd(), ""));
                    }
                    continue;
                }
                String cleanOriginal = WaybackUrlResolver.stripWaybackPrefix(rawUrl);
                if (!contentExtractor.isUsableImageUrl(cleanOriginal)) {
                    replacements.add(new SpanReplacement(ref.removeStart(), ref.removeEnd(), ""));
                    continue;
                }

                MediaAsset asset = resolvedByRawUrl.get(cleanOriginal);
                if (asset == null) {
                    asset = resolveOrDownload(post, archivedBody, cleanOriginal, false, retryFailed);
                    resolvedByRawUrl.put(cleanOriginal, asset);
                    if (asset.getStatus() == MediaStatus.STORED) {
                        storedCount++;
                    } else if (asset.getStatus() == MediaStatus.FAILED) {
                        failedCount++;
                    }
                }

                if (asset.getStatus() == MediaStatus.STORED && asset.getStorageKey() != null) {
                    String localUrl = "/media/" + asset.getStorageKey();
                    if (firstLocalBodyUrl == null) {
                        firstLocalBodyUrl = localUrl;
                        firstStoredBodyAsset = asset;
                    }
                    replacements.add(new SpanReplacement(ref.urlStart(), ref.urlEnd(), localUrl));
                } else {
                    replacements.add(new SpanReplacement(ref.removeStart(), ref.removeEnd(), ""));
                }
            }

            if (!replacements.isEmpty()) {
                String rewritten = applyReplacements(markdown, replacements);
                if (!rewritten.equals(markdown)) {
                    archivedBody.setBodyMarkdown(rewritten);
                    archivedBodyRepository.save(archivedBody);
                }
            }
        }

        String newCover = currentCover;
        if (currentCover != null && !currentCover.isBlank()) {
            if (!currentCover.startsWith("/media/")) {
                String cleanCover = WaybackUrlResolver.stripWaybackPrefix(currentCover);
                if (!contentExtractor.isUsableImageUrl(cleanCover)) {
                    newCover = firstLocalBodyUrl;
                } else {
                    MediaAsset coverAsset = resolvedByRawUrl.get(cleanCover);
                    if (coverAsset == null) {
                        coverAsset = resolveOrDownload(post, archivedBody, cleanCover, true, retryFailed);
                        resolvedByRawUrl.put(cleanCover, coverAsset);
                        if (coverAsset.getStatus() == MediaStatus.STORED) {
                            storedCount++;
                        } else if (coverAsset.getStatus() == MediaStatus.FAILED) {
                            failedCount++;
                        }
                    } else if (!coverAsset.isCover()) {
                        coverAsset.setCover(true);
                        mediaAssetRepository.save(coverAsset);
                    }

                    if (coverAsset.getStatus() == MediaStatus.STORED && coverAsset.getStorageKey() != null) {
                        newCover = "/media/" + coverAsset.getStorageKey();
                    } else {
                        newCover = firstLocalBodyUrl;
                    }
                }
            }
        } else if (firstLocalBodyUrl != null) {
            newCover = firstLocalBodyUrl;
            if (firstStoredBodyAsset != null && !firstStoredBodyAsset.isCover()) {
                firstStoredBodyAsset.setCover(true);
                mediaAssetRepository.save(firstStoredBodyAsset);
            }
        }

        if (retryFailed) {
            for (MediaAsset existingAsset : mediaAssetRepository.findByPostId(post.getId())) {
                if (existingAsset.getStatus() == MediaStatus.FAILED
                        && existingAsset.getOriginalUrl() != null
                        && !resolvedByRawUrl.containsKey(existingAsset.getOriginalUrl())) {
                    MediaAsset retried = resolveOrDownload(
                            post, archivedBody, existingAsset.getOriginalUrl(), existingAsset.isCover(), true);
                    resolvedByRawUrl.put(existingAsset.getOriginalUrl(), retried);
                    if (retried.getStatus() == MediaStatus.STORED && retried.getStorageKey() != null) {
                        storedCount++;
                        if (newCover == null || newCover.isBlank()) {
                            newCover = "/media/" + retried.getStorageKey();
                        }
                    } else if (retried.getStatus() == MediaStatus.FAILED) {
                        failedCount++;
                    }
                }
            }
        }

        if (!Objects.equals(currentCover, newCover)) {
            post.setCoverImageUrl(newCover);
            postRepository.save(post);
        }

        return new PreservationResult(storedCount, failedCount);
    }

    public MediaAsset resolveOrDownload(Post post,
                                        ArchivedBody archivedBody,
                                        String originalUrl,
                                        boolean isCover) {
        return resolveOrDownload(post, archivedBody, originalUrl, isCover, false);
    }

    public MediaAsset resolveOrDownload(Post post,
                                        ArchivedBody archivedBody,
                                        String originalUrl,
                                        boolean isCover,
                                        boolean retryFailed) {
        String cleanOriginal = WaybackUrlResolver.stripWaybackPrefix(originalUrl);
        Optional<MediaAsset> existingForPost = mediaAssetRepository.findByPostIdAndOriginalUrl(post.getId(), cleanOriginal);
        if (existingForPost.isPresent()) {
            MediaAsset existing = existingForPost.get();
            if (isCover && !existing.isCover()) {
                existing.setCover(true);
                mediaAssetRepository.save(existing);
            }
            if (existing.getStatus() == MediaStatus.STORED
                    && existing.getStorageKey() != null
                    && mediaStorage.exists(existing.getStorageKey())) {
                return existing;
            }
            if (existing.getStatus() == MediaStatus.FAILED && !retryFailed) {
                return existing;
            }
        }

        Optional<MediaAsset> reusable = mediaAssetRepository.findFirstByOriginalUrlAndStatus(cleanOriginal, MediaStatus.STORED);
        if (reusable.isPresent()
                && reusable.get().getStorageKey() != null
                && mediaStorage.exists(reusable.get().getStorageKey())) {
            MediaAsset cached = reusable.get();
            MediaAsset asset = existingForPost.orElseGet(MediaAsset::new);
            asset.setPost(post);
            asset.setOriginalUrl(cleanOriginal);
            asset.setWaybackUrl(cached.getWaybackUrl());
            asset.setStorageKey(cached.getStorageKey());
            asset.setContentType(cached.getContentType());
            asset.setSha256(cached.getSha256());
            asset.setCover(asset.isCover() || isCover);
            asset.setStatus(MediaStatus.STORED);
            return mediaAssetRepository.save(asset);
        }

        String waybackTimestamp = resolveWaybackTimestamp(post, archivedBody);
        String primaryWaybackUrl = WaybackUrlResolver.toWaybackImageUrl(cleanOriginal, waybackTimestamp);
        boolean archivedFirst = isArchivedFirst(post, archivedBody);

        MediaAsset asset = existingForPost.orElseGet(MediaAsset::new);
        asset.setPost(post);
        asset.setOriginalUrl(cleanOriginal);
        asset.setWaybackUrl(primaryWaybackUrl);
        asset.setCover(asset.isCover() || isCover);

        List<String> variants = WaybackUrlResolver.buildImageUrlVariants(cleanOriginal);
        Set<String> candidates = new LinkedHashSet<>();
        if (archivedFirst) {
            for (String variant : variants) {
                String wbUrl = WaybackUrlResolver.toWaybackImageUrl(variant, waybackTimestamp);
                if (wbUrl != null) {
                    candidates.add(wbUrl);
                }
            }
            for (String variant : variants) {
                if (!isSameHost(variant, post.getBlog().getBaseUrl())) {
                    candidates.add(variant);
                }
            }
        } else {
            candidates.addAll(variants);
            for (String variant : variants) {
                String wbUrl = WaybackUrlResolver.toWaybackImageUrl(variant, waybackTimestamp);
                if (wbUrl != null) {
                    candidates.add(wbUrl);
                }
            }
        }

        MediaAsset downloadedAsset = tryDownloadCandidates(asset, candidates);
        if (downloadedAsset != null) {
            return downloadedAsset;
        }

        if (archivedFirst || primaryWaybackUrl != null) {
            List<String> cdxCandidates = lookupCdxImageCandidates(cleanOriginal);
            if (!cdxCandidates.isEmpty()) {
                MediaAsset cdxRecovered = tryDownloadCandidates(asset, cdxCandidates);
                if (cdxRecovered != null) {
                    return cdxRecovered;
                }
            }
        }

        asset.setStatus(MediaStatus.FAILED);
        return mediaAssetRepository.save(asset);
    }

    private MediaAsset storeInlineDataImage(Post post, String rawDataUri, boolean isCover) {
        String normalized = contentExtractor.normalizeInlineBase64ImageUri(rawDataUri);
        if (normalized == null) {
            return null;
        }
        int comma = normalized.indexOf(',');
        String payload = normalized.substring(comma + 1);
        long maxBytes = mediaProperties.getMaxFileSizeBytes();
        if ((payload.length() * 3L) / 4L > maxBytes + 4L) {
            log.debug("Rejected oversized inline base64 image for post {} ({} chars)", post.getId(), payload.length());
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            log.debug("Failed decoding inline base64 image for post {}: {}", post.getId(), e.getMessage());
            return null;
        }
        if (bytes.length > maxBytes) {
            log.debug("Rejected oversized decoded inline image for post {} ({} bytes)", post.getId(), bytes.length);
            return null;
        }
        ValidatedImage validated = validateImageBytes(bytes);
        if (validated == null) {
            log.debug("Rejected invalid/tiny inline base64 image for post {}", post.getId());
            return null;
        }
        String sha256 = sha256Hex(bytes);
        String syntheticOriginalUrl = "data:sha256:" + sha256;

        Optional<MediaAsset> existingForPost =
                mediaAssetRepository.findByPostIdAndOriginalUrl(post.getId(), syntheticOriginalUrl);
        if (existingForPost.isPresent()) {
            MediaAsset existing = existingForPost.get();
            if (isCover && !existing.isCover()) {
                existing.setCover(true);
                mediaAssetRepository.save(existing);
            }
            if (existing.getStatus() == MediaStatus.STORED
                    && existing.getStorageKey() != null
                    && mediaStorage.exists(existing.getStorageKey())) {
                return existing;
            }
        }

        try {
            String storageKey = mediaStorage.store(sha256, validated.extension(), bytes);
            MediaAsset asset = existingForPost.orElseGet(MediaAsset::new);
            asset.setPost(post);
            asset.setOriginalUrl(syntheticOriginalUrl);
            asset.setWaybackUrl(null);
            asset.setStorageKey(storageKey);
            asset.setContentType(validated.mimeType());
            asset.setSha256(sha256);
            asset.setCover(asset.isCover() || isCover);
            asset.setStatus(MediaStatus.STORED);
            return mediaAssetRepository.save(asset);
        } catch (IOException e) {
            log.warn("Failed storing inline base64 image for post {}: {}", post.getId(), e.getMessage());
            return null;
        }
    }

    private MediaAsset tryDownloadCandidates(MediaAsset asset, Iterable<String> candidates) {
        for (String targetUrl : candidates) {
            try {
                if (targetUrl.contains("web.archive.org") && mediaProperties.getWaybackMediaDelayMs() > 0) {
                    Thread.sleep(mediaProperties.getWaybackMediaDelayMs());
                }
                IngestionHttpClient.DownloadedBytes downloaded =
                        httpClient.fetchBytes(targetUrl, mediaProperties.getMaxFileSizeBytes(), mediaProperties.getImageTimeoutSeconds());
                ValidatedImage validated = validateImageBytes(downloaded.bytes());
                if (validated == null) {
                    log.debug("Rejected invalid/tiny image from {}", targetUrl);
                    continue;
                }
                String sha256 = sha256Hex(downloaded.bytes());
                String storageKey = mediaStorage.store(sha256, validated.extension(), downloaded.bytes());

                if (targetUrl.contains("web.archive.org")) {
                    asset.setWaybackUrl(targetUrl);
                }
                asset.setSha256(sha256);
                asset.setStorageKey(storageKey);
                asset.setContentType(validated.mimeType());
                asset.setStatus(MediaStatus.STORED);
                return mediaAssetRepository.save(asset);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while downloading media " + targetUrl, e);
            } catch (IOException e) {
                log.debug("Failed downloading media candidate {}: {}", targetUrl, e.getMessage());
            }
        }
        return null;
    }

    private List<String> lookupCdxImageCandidates(String originalUrl) {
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

    private boolean isArchivedFirst(Post post, ArchivedBody archivedBody) {
        return (archivedBody != null && archivedBody.getWaybackTimestamp() != null)
                || post.getWaybackUrl() != null
                || post.getBlog().getActivityStatus() == ActivityStatus.ARCHIVED_ONLY;
    }

    private String resolveWaybackTimestamp(Post post, ArchivedBody archivedBody) {
        if (archivedBody != null && archivedBody.getWaybackTimestamp() != null
                && !archivedBody.getWaybackTimestamp().isBlank()) {
            return archivedBody.getWaybackTimestamp().trim();
        }
        if (post.getPublishedAt() != null) {
            return post.getPublishedAt().withOffsetSameInstant(ZoneOffset.UTC).format(WAYBACK_TS_FORMAT);
        }
        return "2";
    }

    private boolean isSameHost(String imageUrl, String blogBaseUrl) {
        String imgHost = stripWww(UrlNormalizer.extractHost(imageUrl));
        String blogHost = stripWww(UrlNormalizer.extractHost(blogBaseUrl));
        return !imgHost.isBlank() && imgHost.equalsIgnoreCase(blogHost);
    }

    private String stripWww(String host) {
        if (host == null) {
            return "";
        }
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    ValidatedImage validateImageBytes(byte[] bytes) {
        if (bytes == null || bytes.length < MIN_IMAGE_BYTES) {
            return null;
        }
        ValidatedImage detected = detectFormatByMagicBytes(bytes);
        if (detected == null) {
            return null;
        }
        if ("png".equals(detected.extension()) && bytes.length >= 24) {
            int width = ((bytes[16] & 0xFF) << 24) | ((bytes[17] & 0xFF) << 16)
                    | ((bytes[18] & 0xFF) << 8) | (bytes[19] & 0xFF);
            int height = ((bytes[20] & 0xFF) << 24) | ((bytes[21] & 0xFF) << 16)
                    | ((bytes[22] & 0xFF) << 8) | (bytes[23] & 0xFF);
            if (width <= 2 || height <= 2) {
                return null;
            }
        } else if ("gif".equals(detected.extension()) && bytes.length >= 10) {
            int width = (bytes[6] & 0xFF) | ((bytes[7] & 0xFF) << 8);
            int height = (bytes[8] & 0xFF) | ((bytes[9] & 0xFF) << 8);
            if (width <= 2 || height <= 2) {
                return null;
            }
        }
        return detected;
    }

    private ValidatedImage detectFormatByMagicBytes(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return new ValidatedImage("jpg", "image/jpeg");
        }
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && (bytes[4] & 0xFF) == 0x0D && (bytes[5] & 0xFF) == 0x0A
                && (bytes[6] & 0xFF) == 0x1A && (bytes[7] & 0xFF) == 0x0A) {
            return new ValidatedImage("png", "image/png");
        }
        if (bytes.length >= 6) {
            String header = new String(bytes, 0, 6, StandardCharsets.US_ASCII);
            if ("GIF87a".equals(header) || "GIF89a".equals(header)) {
                return new ValidatedImage("gif", "image/gif");
            }
        }
        if (bytes.length >= 12) {
            String riff = new String(bytes, 0, 4, StandardCharsets.US_ASCII);
            String webp = new String(bytes, 8, 4, StandardCharsets.US_ASCII);
            if ("RIFF".equals(riff) && "WEBP".equals(webp)) {
                return new ValidatedImage("webp", "image/webp");
            }
            String ftyp = new String(bytes, 4, 4, StandardCharsets.US_ASCII);
            String brand = new String(bytes, 8, 4, StandardCharsets.US_ASCII);
            if ("ftyp".equals(ftyp) && ("avif".equals(brand) || "avis".equals(brand))) {
                return new ValidatedImage("avif", "image/avif");
            }
        }
        return null;
    }

    private String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private List<MarkdownImageRef> collectMarkdownImages(String markdown) {
        Node document = markdownParser.parse(markdown);
        List<MarkdownImageRef> refs = new ArrayList<>();
        NodeVisitor visitor = new NodeVisitor(
                new VisitHandler<>(Image.class, image -> {
                    String url = image.getUrl().unescape();
                    int removeStart = image.getStartOffset();
                    int removeEnd = image.getEndOffset();
                    if (image.getParent() instanceof Link link
                            && link.getFirstChild() == image
                            && link.getLastChild() == image) {
                        removeStart = link.getStartOffset();
                        removeEnd = link.getEndOffset();
                    }
                    refs.add(new MarkdownImageRef(
                            url,
                            image.getUrl().getStartOffset(),
                            image.getUrl().getEndOffset(),
                            removeStart,
                            removeEnd
                    ));
                })
        );
        visitor.visit(document);
        return refs;
    }

    private String applyReplacements(String markdown, List<SpanReplacement> replacements) {
        List<SpanReplacement> sorted = replacements.stream()
                .sorted(Comparator.comparingInt(SpanReplacement::start).reversed())
                .toList();
        StringBuilder sb = new StringBuilder(markdown);
        int lastStart = Integer.MAX_VALUE;
        for (SpanReplacement rep : sorted) {
            if (rep.end() <= lastStart && rep.start() >= 0 && rep.end() <= sb.length()) {
                sb.replace(rep.start(), rep.end(), rep.replacement());
                lastStart = rep.start();
            }
        }
        return MULTI_NEWLINES.matcher(sb.toString().trim()).replaceAll("\n\n");
    }

    record ValidatedImage(String extension, String mimeType) {
    }

    private record MarkdownImageRef(String url, int urlStart, int urlEnd, int removeStart, int removeEnd) {
    }

    private record SpanReplacement(int start, int end, String replacement) {
    }

    private record CdxImageCapture(String timestamp, String originalUrl) {
    }

    public record PreservationResult(int storedCount, int failedCount) {
    }
}

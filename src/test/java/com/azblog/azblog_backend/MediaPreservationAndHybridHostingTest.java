package com.azblog.azblog_backend;

import com.azblog.azblog_backend.blog.ActivityStatus;
import com.azblog.azblog_backend.blog.Blog;
import com.azblog.azblog_backend.blog.ExtractionConfig;
import com.azblog.azblog_backend.blog.HostingMode;
import com.azblog.azblog_backend.ingestion.ContentExtractor;
import com.azblog.azblog_backend.ingestion.IngestionHttpClient;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.media.LocalFileMediaStorage;
import com.azblog.azblog_backend.media.MediaAsset;
import com.azblog.azblog_backend.media.MediaAssetRepository;
import com.azblog.azblog_backend.media.MediaPreservationService;
import com.azblog.azblog_backend.media.MediaProperties;
import com.azblog.azblog_backend.media.MediaStatus;
import com.azblog.azblog_backend.media.WaybackUrlResolver;
import com.azblog.azblog_backend.post.ArchivedBody;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.Post;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.post.PostService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MediaPreservationAndHybridHostingTest {

    @TempDir
    Path tempDir;

    @Test
    void localFileMediaStorageStoresResolvesAndBlocksPathTraversal() throws Exception {
        MediaProperties props = new MediaProperties();
        props.setStorageDir(tempDir.toString());
        LocalFileMediaStorage storage = new LocalFileMediaStorage(props);

        String sha = "b".repeat(64);
        String key = storage.store(sha, "png", createTestPngBytes(32, 32));

        assertThat(key).isEqualTo(sha + ".png");
        assertThat(storage.exists(key)).isTrue();
        assertThat(storage.resolvePath(key)).isPresent();
        assertThat(storage.resolvePath("../etc/passwd")).isEmpty();
        assertThat(storage.resolvePath(sha + ".svg")).isEmpty();
    }

    @Test
    void waybackUrlResolverStripsAndBuildsImUrls() {
        String original = "http://alinovruzov.com/wp-content/uploads/2010/01/pic.jpg";
        String wrapped = "https://web.archive.org/web/20120405120000im_/http://alinovruzov.com/wp-content/uploads/2010/01/pic.jpg";

        assertThat(WaybackUrlResolver.stripWaybackPrefix(wrapped)).isEqualTo(original);
        assertThat(WaybackUrlResolver.toWaybackImageUrl(original, "20120405120000")).isEqualTo(wrapped);
        assertThat(WaybackUrlResolver.toWaybackImageUrl(original, null))
                .isEqualTo("https://web.archive.org/web/2im_/" + original);
    }

    @Test
    void hybridHostingPolicyMirrorsPre2015AndArchivedOnlyButRedirectsPost2015Active() {
        Blog liveBlog = new Blog();
        liveBlog.setHostingMode(HostingMode.EXTERNAL_LINK);
        liveBlog.setActivityStatus(ActivityStatus.DORMANT_LIVE);
        liveBlog.setMirrorBeforeDate(LocalDate.of(2015, 1, 1));

        OffsetDateTime pre2015 = OffsetDateTime.of(2014, 12, 31, 23, 59, 0, 0, ZoneOffset.UTC);
        OffsetDateTime post2015 = OffsetDateTime.of(2015, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

        assertThat(liveBlog.shouldMirrorLocally(pre2015)).isTrue();
        assertThat(liveBlog.shouldMirrorLocally(post2015)).isFalse();

        Post prePost = new Post();
        prePost.setBlog(liveBlog);
        prePost.setPublishedAt(pre2015);
        assertThat(PostService.resolveEffectiveHostingMode(prePost, true)).isEqualTo(HostingMode.ARCHIVED_MIRROR);

        Post postPost = new Post();
        postPost.setBlog(liveBlog);
        postPost.setPublishedAt(post2015);
        assertThat(PostService.resolveEffectiveHostingMode(postPost, true)).isEqualTo(HostingMode.EXTERNAL_LINK);

        Post waybackRecoveredPost = new Post();
        waybackRecoveredPost.setBlog(liveBlog);
        waybackRecoveredPost.setPublishedAt(post2015);
        waybackRecoveredPost.setWaybackUrl("https://web.archive.org/web/20160101/https://example.com/post");
        assertThat(PostService.resolveEffectiveHostingMode(waybackRecoveredPost, true))
                .isEqualTo(HostingMode.ARCHIVED_MIRROR);
    }

    @Test
    void mediaPreservationRewritesStoredImagesAndCleanlyRemovesBrokenOnes() throws Exception {
        MediaProperties mediaProps = new MediaProperties();
        mediaProps.setStorageDir(tempDir.toString());
        mediaProps.setWaybackMediaDelayMs(0L);
        LocalFileMediaStorage storage = new LocalFileMediaStorage(mediaProps);

        byte[] validPng = createTestPngBytes(32, 32);
        IngestionHttpClient stubHttp = new IngestionHttpClient(new IngestionProperties()) {
            @Override
            public String fetchUtf8(String url) {
                return "[]";
            }

            @Override
            public DownloadedBytes fetchBytes(String url, long maxBytes, int timeoutSeconds) throws IOException {
                if (url.contains("good.png")) {
                    return new DownloadedBytes(validPng, "image/png");
                }
                throw new IOException("HTTP 404 fetching " + url);
            }
        };

        MediaAssetRepository mediaRepo = createStubRepo(MediaAssetRepository.class);
        PostRepository postRepo = createStubRepo(PostRepository.class);
        ArchivedBodyRepository bodyRepo = createStubRepo(ArchivedBodyRepository.class);

        MediaPreservationService service = new MediaPreservationService(
                mediaRepo, storage, stubHttp, mediaProps, new ContentExtractor(), postRepo, bodyRepo, new ObjectMapper());

        Blog blog = new Blog();
        blog.setBaseUrl("https://example.az/");
        blog.setActivityStatus(ActivityStatus.DORMANT_LIVE);

        Post post = new Post();
        setPostId(post, 42L);
        post.setBlog(blog);
        post.setCoverImageUrl("https://example.az/dead-cover.png");

        ArchivedBody body = new ArchivedBody();
        body.setPost(post);
        body.setBodyMarkdown("""
                Birinci abzas.

                ![Yaxşı şəkil](https://example.az/good.png "Başlıq")

                ![Ölü şəkil](https://example.az/missing.png)

                [![Ölü link şəkil](https://example.az/missing.png)](https://example.az/missing.png)

                Son abzas.
                """);

        MediaPreservationService.PreservationResult result = service.preserveMediaForPost(post, body);

        assertThat(result.storedCount()).isEqualTo(1);
        assertThat(result.failedCount()).isEqualTo(2);
        assertThat(body.getBodyMarkdown()).contains("![Yaxşı şəkil](/media/");
        assertThat(body.getBodyMarkdown()).contains("\"Başlıq\"");
        assertThat(body.getBodyMarkdown()).doesNotContain("missing.png");
        assertThat(body.getBodyMarkdown()).doesNotContain("[](");
        assertThat(post.getCoverImageUrl()).startsWith("/media/").endsWith(".png");
        assertThat(MediaStatus.STORED).isNotNull();
    }

    @Test
    void waybackUrlResolverUnwrapsPhotonProxyAndBuildsImageVariants() {
        String photon = "https://i2.wp.com/rasional.org/wp-content/uploads/2021/02/photo.jpg?fit=2048%2C1431&ssl=1";
        assertThat(WaybackUrlResolver.unwrapPhotonProxy(photon))
                .isEqualTo("https://rasional.org/wp-content/uploads/2021/02/photo.jpg?fit=2048%2C1431&ssl=1");

        assertThat(WaybackUrlResolver.buildImageUrlVariants(photon))
                .containsExactly(
                        photon,
                        "https://rasional.org/wp-content/uploads/2021/02/photo.jpg?fit=2048%2C1431&ssl=1",
                        "https://i2.wp.com/rasional.org/wp-content/uploads/2021/02/photo.jpg",
                        "https://rasional.org/wp-content/uploads/2021/02/photo.jpg",
                        "http://rasional.org/wp-content/uploads/2021/02/photo.jpg"
                );
    }

    @Test
    void mediaPreservationRecoversImageViaWaybackCdxFallbackWhenPrimaryImFails() throws Exception {
        MediaProperties mediaProps = new MediaProperties();
        mediaProps.setStorageDir(tempDir.toString());
        mediaProps.setWaybackMediaDelayMs(0L);
        LocalFileMediaStorage storage = new LocalFileMediaStorage(mediaProps);

        byte[] validPng = createTestPngBytes(64, 64);
        String originalImg = "https://alinovruzov.files.wordpress.com/2018/02/nesimi_film.jpg";
        String cdxImgWithQuery = "https://alinovruzov.files.wordpress.com/2018/02/nesimi_film.jpg?w=1024&h=717";

        IngestionHttpClient stubHttp = new IngestionHttpClient(new IngestionProperties()) {
            @Override
            public String fetchUtf8(String url) {
                if (url.contains("web.archive.org/cdx/search/cdx")) {
                    return """
                            [["timestamp","original"],
                            ["20180803005454","%s"]]
                            """.formatted(cdxImgWithQuery);
                }
                return "[]";
            }

            @Override
            public DownloadedBytes fetchBytes(String url, long maxBytes, int timeoutSeconds) throws IOException {
                if (url.equals("https://web.archive.org/web/20180803005454im_/" + cdxImgWithQuery)) {
                    return new DownloadedBytes(validPng, "image/png");
                }
                throw new IOException("HTTP 404 fetching " + url);
            }
        };

        MediaPreservationService service = new MediaPreservationService(
                createStubRepo(MediaAssetRepository.class),
                storage,
                stubHttp,
                mediaProps,
                new ContentExtractor(),
                createStubRepo(PostRepository.class),
                createStubRepo(ArchivedBodyRepository.class),
                new ObjectMapper()
        );

        Blog blog = new Blog();
        blog.setBaseUrl("http://alinovruzov.com/");
        blog.setActivityStatus(ActivityStatus.ARCHIVED_ONLY);

        Post post = new Post();
        setPostId(post, 77L);
        post.setBlog(blog);
        post.setWaybackUrl("https://web.archive.org/web/20180904040001/http://alinovruzov.com/2018/02/nesimi/");

        ArchivedBody body = new ArchivedBody();
        body.setPost(post);
        body.setWaybackTimestamp("20180904040001");
        body.setBodyMarkdown("Mətn\n\n![Nəsimi](" + originalImg + ")");

        MediaPreservationService.PreservationResult result = service.preserveMediaForPost(post, body, true);
        assertThat(result.storedCount()).isEqualTo(1);
        assertThat(result.failedCount()).isZero();
        assertThat(body.getBodyMarkdown()).contains("![Nəsimi](/media/");
        assertThat(post.getCoverImageUrl()).startsWith("/media/").endsWith(".png");
    }

    @Test
    void contentExtractorPreservesInlineBase64RasterImagesAndRespectsLazyLoadHttpUrls() {
        ContentExtractor extractor = new ContentExtractor();
        String b64 = Base64.getEncoder().encodeToString(createTestPngBytes(320, 240));
        // Insert a newline inside base64 to verify whitespace normalization
        String wrappedB64 = b64.substring(0, 64) + "\n" + b64.substring(64);
        String tinyGif = "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7";
        String svgData = "data:image/svg+xml;base64," + "A".repeat(400);

        String html = """
                <html lang="az">
                <body>
                <div id="Blog1">
                  <div class="post-body" id="post-body-123">
                    <p>Bu, 5-ci sinif ədəbiyyat dərsliyidir.</p>
                    <img alt="Dərslik" src="data:image/png;base64,%s" />
                    <img alt="Lazy" src="data:image/png;base64,%s" data-src="https://example.az/full.jpg" />
                    <img alt="Tiny" src="%s" />
                    <img alt="Svg" src="%s" />
                  </div>
                </div>
                </body>
                </html>
                """.formatted(wrappedB64, b64, tinyGif, svgData);

        ExtractionConfig config = new ExtractionConfig();
        config.setContentSelector("#Blog1 .post-body, .post-body[id^='post-body-']");

        ContentExtractor.ExtractedContent extracted = extractor.extractFromHtml(
                "https://zaurqurban.blogspot.com/2012/09/test.html", html, config, false);

        assertThat(extracted.markdown()).contains("![Dərslik](data:image/png;base64," + b64 + ")");
        assertThat(extracted.markdown()).contains("![Lazy](https://example.az/full.jpg)");
        assertThat(extracted.markdown()).doesNotContain("R0lGODlh");
        assertThat(extracted.markdown()).doesNotContain("image/svg+xml");

        // Image-only post matched by explicit contentSelector must not be lost
        String imageOnlyHtml = """
                <html><body>
                <div id="Blog1"><div class="post-body" id="post-body-999">
                  <img alt="" src="data:image/png;base64,%s" />
                </div></div>
                <div class="sidebar">Lots of unrelated sidebar text that is way longer than eighty characters to trigger fallback.</div>
                </body></html>
                """.formatted(b64);
        ContentExtractor.ExtractedContent imageOnly = extractor.extractFromHtml(
                "https://zaurqurban.blogspot.com/2011/05/img-only.html", imageOnlyHtml, config, false);
        assertThat(imageOnly.markdown()).contains("![](data:image/png;base64," + b64 + ")");
        assertThat(imageOnly.plainText()).doesNotContain("sidebar text");

        // extractFirstImageFromFragment should NOT return raw data: URIs for external cover fields
        assertThat(extractor.extractFirstImageFromFragment("<img src=\"data:image/png;base64," + b64 + "\" />"))
                .isNull();
    }

    @Test
    void mediaPreservationDecodesAndStoresInlineBase64ImagesLocally() throws Exception {
        MediaProperties mediaProps = new MediaProperties();
        mediaProps.setStorageDir(tempDir.toString());
        LocalFileMediaStorage storage = new LocalFileMediaStorage(mediaProps);

        List<MediaAsset> savedAssets = new ArrayList<>();
        MediaAssetRepository mediaRepo = (MediaAssetRepository) Proxy.newProxyInstance(
                MediaAssetRepository.class.getClassLoader(),
                new Class<?>[]{MediaAssetRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        MediaAsset asset = (MediaAsset) args[0];
                        savedAssets.add(asset);
                        yield asset;
                    }
                    case "findByPostId" -> List.of();
                    case "findByPostIdAndOriginalUrl", "findFirstByOriginalUrlAndStatus" -> Optional.empty();
                    default -> null;
                }
        );

        MediaPreservationService service = new MediaPreservationService(
                mediaRepo,
                storage,
                new IngestionHttpClient(new IngestionProperties()),
                mediaProps,
                new ContentExtractor(),
                createStubRepo(PostRepository.class),
                createStubRepo(ArchivedBodyRepository.class),
                new ObjectMapper()
        );

        Blog blog = new Blog();
        blog.setBaseUrl("https://zaurqurban.blogspot.com/");
        blog.setActivityStatus(ActivityStatus.DORMANT_LIVE);

        Post post = new Post();
        setPostId(post, 2635L);
        post.setBlog(blog);

        String validB64 = Base64.getEncoder().encodeToString(createTestPngBytes(644, 484));
        String bogusB64 = Base64.getEncoder().encodeToString("not-a-valid-png-payload-".repeat(12).getBytes());

        ArchivedBody body = new ArchivedBody();
        body.setPost(post);
        body.setBodyMarkdown("""
                Bu, 5-ci sinif ədəbiyyat dərsliyidir.

                ![](data:image/png;base64,%s)

                ![](data:image/png;base64,%s)
                """.formatted(validB64, bogusB64));

        MediaPreservationService.PreservationResult result = service.preserveMediaForPost(post, body, true);

        assertThat(result.storedCount()).isEqualTo(1);
        assertThat(result.failedCount()).isEqualTo(1);
        assertThat(body.getBodyMarkdown()).contains("![](/media/");
        assertThat(body.getBodyMarkdown()).doesNotContain("data:image/");
        assertThat(post.getCoverImageUrl()).startsWith("/media/").endsWith(".png");
        assertThat(savedAssets).isNotEmpty();
        MediaAsset storedAsset = savedAssets.getFirst();
        assertThat(storedAsset.getOriginalUrl()).startsWith("data:sha256:");
        assertThat(storedAsset.getStatus()).isEqualTo(MediaStatus.STORED);
        assertThat(storedAsset.isCover()).isTrue();
        assertThat(storage.exists(storedAsset.getStorageKey())).isTrue();
    }

    private void setPostId(Post post, Long id) throws Exception {
        Field idField = Post.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(post, id);
    }

    @SuppressWarnings("unchecked")
    private <T> T createStubRepo(Class<T> iface) {
        return (T) Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> args[0];
                    case "findByPostId" -> java.util.List.of();
                    case "findByPostIdAndOriginalUrl", "findFirstByOriginalUrlAndStatus" -> Optional.empty();
                    default -> null;
                }
        );
    }

    private byte[] createTestPngBytes(int width, int height) {
        byte[] bytes = new byte[200];
        // PNG magic signature
        bytes[0] = (byte) 0x89;
        bytes[1] = 'P';
        bytes[2] = 'N';
        bytes[3] = 'G';
        bytes[4] = 0x0D;
        bytes[5] = 0x0A;
        bytes[6] = 0x1A;
        bytes[7] = 0x0A;
        // IHDR chunk length (13) + type
        bytes[11] = 13;
        bytes[12] = 'I';
        bytes[13] = 'H';
        bytes[14] = 'D';
        bytes[15] = 'R';
        // Big-endian width & height
        bytes[16] = (byte) ((width >>> 24) & 0xFF);
        bytes[17] = (byte) ((width >>> 16) & 0xFF);
        bytes[18] = (byte) ((width >>> 8) & 0xFF);
        bytes[19] = (byte) (width & 0xFF);
        bytes[20] = (byte) ((height >>> 24) & 0xFF);
        bytes[21] = (byte) ((height >>> 16) & 0xFF);
        bytes[22] = (byte) ((height >>> 8) & 0xFF);
        bytes[23] = (byte) (height & 0xFF);
        return bytes;
    }
}

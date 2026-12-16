package com.azblog.azblog_backend.media;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.Resource;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3MediaStorageTest {

    private static final String SHA = "a".repeat(64);
    private static final String KEY = SHA + ".jpg";

    @Test
    void storeUploadsWithPrefixContentTypeAndImmutableCacheControl() throws Exception {
        S3Client s3 = mock(S3Client.class);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("not found").build());
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        S3MediaStorage storage = new S3MediaStorage(s3, "bucketeer-test", "/media");
        byte[] payload = "fake-jpeg-bytes".getBytes(StandardCharsets.UTF_8);

        String stored = storage.store(SHA, "jpg", payload);

        assertThat(stored).isEqualTo(KEY);
        ArgumentCaptor<PutObjectRequest> captor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(captor.capture(), any(RequestBody.class));
        assertThat(captor.getValue().bucket()).isEqualTo("bucketeer-test");
        assertThat(captor.getValue().key()).isEqualTo("media/" + KEY);
        assertThat(captor.getValue().contentType()).isEqualTo("image/jpeg");
        assertThat(captor.getValue().cacheControl()).isEqualTo("public, max-age=31536000, immutable");
        assertThat(captor.getValue().contentLength()).isEqualTo(payload.length);
    }

    @Test
    void storeSkipsPutWhenObjectAlreadyExists() throws Exception {
        S3Client s3 = mock(S3Client.class);
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().build());

        S3MediaStorage storage = new S3MediaStorage(s3, "bucketeer-test", "media/");
        String stored = storage.store(SHA, "jpg", new byte[]{1, 2, 3});

        assertThat(stored).isEqualTo(KEY);
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void rejectsPathTraversalAndDisallowedExtensions() {
        S3Client s3 = mock(S3Client.class);
        S3MediaStorage storage = new S3MediaStorage(s3, "bucketeer-test", "media/");

        assertThatThrownBy(() -> storage.store(SHA, "svg", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(storage.loadResource("../etc/passwd")).isEmpty();
        assertThat(storage.exists(SHA + ".svg")).isFalse();
        verify(s3, never()).headObject(any(HeadObjectRequest.class));
        verify(s3, never()).getObject(any(GetObjectRequest.class));
    }

    @Test
    void loadResourceStreamsContentAndReturnsEmptyOn404() throws Exception {
        S3Client s3 = mock(S3Client.class);
        byte[] payload = "image-payload".getBytes(StandardCharsets.UTF_8);
        GetObjectResponse response = GetObjectResponse.builder()
                .contentLength((long) payload.length)
                .build();
        ResponseInputStream<GetObjectResponse> stream = new ResponseInputStream<>(
                response, AbortableInputStream.create(new ByteArrayInputStream(payload)));

        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(stream);

        S3MediaStorage storage = new S3MediaStorage(s3, "bucketeer-test", "media/");
        Optional<Resource> loaded = storage.loadResource(KEY);

        assertThat(loaded).isPresent();
        assertThat(loaded.get().contentLength()).isEqualTo(payload.length);
        assertThat(loaded.get().getFilename()).isEqualTo(KEY);
        assertThat(loaded.get().getContentAsByteArray()).isEqualTo(payload);

        when(s3.getObject(any(GetObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).message("Not Found").build());
        assertThat(storage.loadResource(KEY)).isEmpty();
    }
}

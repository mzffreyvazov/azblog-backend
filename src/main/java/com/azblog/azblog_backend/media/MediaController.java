package com.azblog.azblog_backend.media;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@RestController
public class MediaController {

    private static final MediaType MEDIA_TYPE_WEBP = MediaType.parseMediaType("image/webp");
    private static final MediaType MEDIA_TYPE_AVIF = MediaType.parseMediaType("image/avif");

    private final MediaStorage mediaStorage;

    public MediaController(MediaStorage mediaStorage) {
        this.mediaStorage = mediaStorage;
    }

    @GetMapping("/media/{filename}")
    public ResponseEntity<Resource> serveMedia(@PathVariable("filename") String filename) {
        Optional<URI> directUrl = mediaStorage.resolveDirectUrl(filename);
        if (directUrl.isPresent()) {
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(directUrl.get())
                    .cacheControl(CacheControl.maxAge(12, TimeUnit.HOURS).cachePublic())
                    .build();
        }

        Resource resource = mediaStorage.loadResource(filename)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media not found"));

        return ResponseEntity.ok()
                .contentType(resolveMediaType(filename))
                .cacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic().immutable())
                .body(resource);
    }

    private MediaType resolveMediaType(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return MediaType.IMAGE_JPEG;
        }
        if (lower.endsWith(".png")) {
            return MediaType.IMAGE_PNG;
        }
        if (lower.endsWith(".gif")) {
            return MediaType.IMAGE_GIF;
        }
        if (lower.endsWith(".webp")) {
            return MEDIA_TYPE_WEBP;
        }
        if (lower.endsWith(".avif")) {
            return MEDIA_TYPE_AVIF;
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }
}

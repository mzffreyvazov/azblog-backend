package com.azblog.azblog_backend.media;

import java.nio.charset.StandardCharsets;

/**
 * Validates downloaded or inline raster image payloads using file magic bytes
 * and rejects tiny 1x1 / 2x2 tracking pixels.
 */
public final class ImageMagicByteValidator {

    private static final int MIN_IMAGE_BYTES = 150;

    private ImageMagicByteValidator() {
    }

    public static ValidatedImage validate(byte[] bytes) {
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

    private static ValidatedImage detectFormatByMagicBytes(byte[] bytes) {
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

    public record ValidatedImage(String extension, String mimeType) {
    }
}

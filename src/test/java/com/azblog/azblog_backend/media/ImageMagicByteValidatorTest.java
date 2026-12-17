package com.azblog.azblog_backend.media;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ImageMagicByteValidatorTest {

    @Test
    void validatesSupportedFormatsAndRejectsTrackingPixels() {
        byte[] jpeg = new byte[200];
        jpeg[0] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD8;
        jpeg[2] = (byte) 0xFF;
        assertThat(ImageMagicByteValidator.validate(jpeg))
                .isEqualTo(new ImageMagicByteValidator.ValidatedImage("jpg", "image/jpeg"));

        byte[] tinyPng = png(1, 1);
        assertThat(ImageMagicByteValidator.validate(tinyPng)).isNull();

        byte[] realPng = png(32, 32);
        assertThat(ImageMagicByteValidator.validate(realPng))
                .isEqualTo(new ImageMagicByteValidator.ValidatedImage("png", "image/png"));

        byte[] tinyGif = new byte[200];
        tinyGif[0] = 'G'; tinyGif[1] = 'I'; tinyGif[2] = 'F';
        tinyGif[3] = '8'; tinyGif[4] = '9'; tinyGif[5] = 'a';
        tinyGif[6] = 1; tinyGif[8] = 1;
        assertThat(ImageMagicByteValidator.validate(tinyGif)).isNull();

        byte[] tooSmall = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
        assertThat(ImageMagicByteValidator.validate(tooSmall)).isNull();
    }

    private byte[] png(int width, int height) {
        byte[] bytes = new byte[200];
        bytes[0] = (byte) 0x89;
        bytes[1] = 'P'; bytes[2] = 'N'; bytes[3] = 'G';
        bytes[4] = 0x0D; bytes[5] = 0x0A; bytes[6] = 0x1A; bytes[7] = 0x0A;
        bytes[16] = (byte) (width >>> 24);
        bytes[17] = (byte) (width >>> 16);
        bytes[18] = (byte) (width >>> 8);
        bytes[19] = (byte) width;
        bytes[20] = (byte) (height >>> 24);
        bytes[21] = (byte) (height >>> 16);
        bytes[22] = (byte) (height >>> 8);
        bytes[23] = (byte) height;
        return bytes;
    }
}

package com.example.courtbooking.storage;

import com.example.courtbooking.common.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageTypeTest {

    private static final byte[] PNG_HEADER = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    private static final byte[] JPEG_HEADER = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0, 0, 0, 0, 0, 0, 0};
    private static final byte[] WEBP_HEADER = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

    @Test
    void detectsPngJpegAndWebpByMagicBytes() {
        assertThat(ImageType.detect(PNG_HEADER)).isEqualTo(ImageType.PNG);
        assertThat(ImageType.detect(JPEG_HEADER)).isEqualTo(ImageType.JPEG);
        assertThat(ImageType.detect(WEBP_HEADER)).isEqualTo(ImageType.WEBP);
    }

    @Test
    void rejectsTextFileThatClaimsToBePng() {
        // Client says "image/png" and names it .png, but the bytes are a script
        var fake = new MockMultipartFile("file", "photo.png", "image/png",
                "#!/bin/sh\nrm -rf /".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> ImageType.detect(fake)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void rejectsEmptyFile() {
        var empty = new MockMultipartFile("file", "a.png", "image/png", new byte[0]);

        assertThatThrownBy(() -> ImageType.detect(empty))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("File is empty");
    }

    @Test
    void rejectsFileShorterThanAnyHeader() {
        assertThatThrownBy(() -> ImageType.detect(new byte[]{(byte) 0xFF}))
                .isInstanceOf(BadRequestException.class);
    }
}

package com.example.courtbooking.storage;

import com.example.courtbooking.common.exception.BadRequestException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

/**
 * Image formats we accept, recognised by their first bytes ("magic bytes").
 * The Content-Type header and the file name are chosen by the client and can lie,
 * e.g. a script renamed to photo.png; the file's own bytes cannot.
 */
public enum ImageType {
    JPEG("jpg", "image/jpeg"),
    PNG("png", "image/png"),
    WEBP("webp", "image/webp");

    private final String extension;
    private final String contentType;

    ImageType(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    /** Returns the image type, or throws 400 if the file is empty or not a supported image. */
    public static ImageType detect(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("File is empty");
        }
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(12);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read uploaded file", e);
        }
        return detect(head);
    }

    static ImageType detect(byte[] head) {
        // JPEG: FF D8 FF
        if (startsWith(head, 0xFF, 0xD8, 0xFF)) {
            return JPEG;
        }
        // PNG: 89 'P' 'N' 'G' 0D 0A 1A 0A
        if (startsWith(head, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return PNG;
        }
        // WEBP: "RIFF" <4 bytes size> "WEBP"
        if (head.length >= 12 && startsWith(head, 'R', 'I', 'F', 'F')
                && Arrays.equals(Arrays.copyOfRange(head, 8, 12), new byte[]{'W', 'E', 'B', 'P'})) {
            return WEBP;
        }
        throw new BadRequestException("Only JPEG, PNG or WEBP images are allowed");
    }

    private static boolean startsWith(byte[] data, int... prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((data[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}

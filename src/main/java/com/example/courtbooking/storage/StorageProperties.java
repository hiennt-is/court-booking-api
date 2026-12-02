package com.example.courtbooking.storage;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Binds {@code app.storage.*}. {@code type} picks the implementation:
 * {@code local} (development, files in a folder) or {@code s3} (production, AWS S3).
 */
@Validated
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(
        @NotNull Type type,
        /* Folder for uploaded files when type = local. */
        @NotBlank String localDir,
        @Valid S3 s3
) {
    public enum Type {
        LOCAL,
        S3
    }

    /**
     * @param bucket     private bucket name (no public access; images are served by presigned URLs)
     * @param region     e.g. ap-southeast-1
     * @param presignTtl how long a generated image URL stays valid
     */
    public record S3(String bucket, String region, Duration presignTtl) {
    }
}

package com.example.courtbooking.storage;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Binds {@code app.storage.*} from application.yml. */
@Validated
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(
        /* Folder for uploaded files when stored on local disk. */
        @NotBlank String localDir
) {
}

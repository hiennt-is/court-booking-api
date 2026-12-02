package com.example.courtbooking.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalStorageServiceTest {

    @TempDir
    Path tempDir;   // JUnit creates an empty folder for each test and deletes it afterwards

    LocalStorageService storage;

    @BeforeEach
    void setUp() {
        storage = new LocalStorageService(new StorageProperties(StorageProperties.Type.LOCAL, tempDir.toString(), null));
    }

    @Test
    void storesFileUnderKeyAndBuildsUrl() throws Exception {
        byte[] data = {1, 2, 3};

        storage.store("courts/1/a.png", new ByteArrayInputStream(data), data.length, "image/png");

        assertThat(Files.readAllBytes(tempDir.resolve("courts/1/a.png"))).containsExactly(1, 2, 3);
        assertThat(storage.urlFor("courts/1/a.png")).isEqualTo("/uploads/courts/1/a.png");
    }

    @Test
    void deleteRemovesFileAndIgnoresMissingOnes() {
        storage.store("courts/1/a.png", new ByteArrayInputStream(new byte[]{1}), 1, "image/png");

        storage.delete("courts/1/a.png");
        storage.delete("courts/1/does-not-exist.png");   // must not throw

        assertThat(tempDir.resolve("courts/1/a.png")).doesNotExist();
    }

    @Test
    void refusesKeysThatEscapeTheUploadFolder() {
        assertThatThrownBy(() -> storage.store("../../evil.sh",
                new ByteArrayInputStream(new byte[]{1}), 1, "text/plain"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(tempDir.getParent().resolve("evil.sh")).doesNotExist();
    }
}

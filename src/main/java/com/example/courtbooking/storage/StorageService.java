package com.example.courtbooking.storage;

import java.io.InputStream;

/**
 * Where uploaded files live. The rest of the app only knows "keys" such as
 * {@code courts/3/0c9e....png}; it never knows whether the bytes sit on local disk or in S3.
 * Week 4 adds an S3 implementation without touching CourtService.
 */
public interface StorageService {

    /** Saves the bytes under {@code key}, replacing any existing file with that key. */
    void store(String key, InputStream data, long size, String contentType);

    /** Deletes the file. Does nothing if it does not exist. */
    void delete(String key);

    /**
     * URL a browser can use to load the file. Computed on every response rather than stored,
     * because S3 presigned URLs expire after a few minutes.
     */
    String urlFor(String key);
}

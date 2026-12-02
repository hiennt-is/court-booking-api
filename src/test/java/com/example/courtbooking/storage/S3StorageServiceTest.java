package com.example.courtbooking.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.io.ByteArrayInputStream;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * No AWS account needed: the S3 client is a Mockito mock, and the presigner is a REAL presigner
 * with dummy keys. Presigning is pure local cryptography (no network call), so we can check the
 * generated URL for real.
 */
class S3StorageServiceTest {

    private final S3Client s3 = mock(S3Client.class);
    private S3Presigner presigner;
    private S3StorageService storage;

    @BeforeEach
    void setUp() {
        presigner = S3Presigner.builder()
                .region(Region.AP_SOUTHEAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("AKIAEXAMPLEEXAMPLE00", "dummy-secret-for-tests-only")))
                .build();
        storage = new S3StorageService(s3, presigner, "court-images-test", Duration.ofMinutes(15));
    }

    @AfterEach
    void tearDown() {
        presigner.close();
    }

    @Test
    void storeUploadsToTheBucketWithKeyAndContentType() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};

        storage.store("courts/7/abc.png", new ByteArrayInputStream(png), png.length, "image/png");

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(request.capture(), any(RequestBody.class));
        assertThat(request.getValue().bucket()).isEqualTo("court-images-test");
        assertThat(request.getValue().key()).isEqualTo("courts/7/abc.png");
        assertThat(request.getValue().contentType()).isEqualTo("image/png");
    }

    @Test
    void deleteRemovesTheObject() {
        storage.delete("courts/7/abc.png");

        ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("court-images-test");
        assertThat(request.getValue().key()).isEqualTo("courts/7/abc.png");
    }

    @Test
    void urlIsAPresignedLinkThatExpiresIn15Minutes() {
        String url = storage.urlFor("courts/7/abc.png");

        assertThat(url)
                .startsWith("https://court-images-test.s3.ap-southeast-1.amazonaws.com/courts/7/abc.png?")
                .contains("X-Amz-Expires=900")          // 15 minutes
                .contains("X-Amz-Signature=")           // signed, so it cannot be altered
                .doesNotContain("dummy-secret");        // the secret key itself never appears
    }
}

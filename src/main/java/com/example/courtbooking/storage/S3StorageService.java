package com.example.courtbooking.storage;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.io.InputStream;
import java.time.Duration;

/**
 * Stores court images in a PRIVATE S3 bucket (production).
 *
 * The bucket blocks all public access. A browser gets an image through a presigned URL: a normal
 * S3 URL plus a signature that is valid for {@code presignTtl} only. Nobody can list the bucket or
 * keep using an old link, and no AWS credentials ever reach the client.
 *
 * Credentials: none in code or config. On EC2 the SDK reads them from the instance's IAM role
 * (DefaultCredentialsProvider), so there are no access keys to leak. See S3StorageConfig.
 *
 * Created as a bean by S3StorageConfig when app.storage.type=s3; CourtService only knows the
 * StorageService interface, so switching from local disk to S3 needed no change there.
 */
public class S3StorageService implements StorageService {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;
    private final Duration presignTtl;

    public S3StorageService(S3Client s3, S3Presigner presigner, String bucket, Duration presignTtl) {
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket;
        this.presignTtl = presignTtl;
    }

    @Override
    public void store(String key, InputStream data, long size, String contentType) {
        s3.putObject(PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .build(),
                RequestBody.fromInputStream(data, size));
    }

    @Override
    public void delete(String key) {
        // S3 deletes are idempotent: deleting a missing key succeeds, matching the interface contract
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
    }

    /** Signing happens locally with the role's credentials: no network call per image. */
    @Override
    public String urlFor(String key) {
        GetObjectPresignRequest request = GetObjectPresignRequest.builder()
                .signatureDuration(presignTtl)
                .getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(key).build())
                .build();
        return presigner.presignGetObject(request).url().toString();
    }
}

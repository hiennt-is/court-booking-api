package com.example.courtbooking.storage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Active only when app.storage.type=s3. The AWS clients are created here, so in development
 * (type=local) no AWS credentials or network access are needed at all.
 *
 * DefaultCredentialsProvider looks, in order, at env variables, ~/.aws, ..., and finally the
 * EC2 instance metadata. On EC2 with an IAM role attached it finds temporary credentials there,
 * which AWS rotates automatically.
 */
@Configuration
@ConditionalOnProperty(name = "app.storage.type", havingValue = "s3")
public class S3StorageConfig {

    @Bean(destroyMethod = "close")
    S3Client s3Client(StorageProperties props) {
        return S3Client.builder()
                .region(Region.of(requireS3(props).region()))
                .credentialsProvider(DefaultCredentialsProvider.builder().build())
                .build();
    }

    @Bean(destroyMethod = "close")
    S3Presigner s3Presigner(StorageProperties props) {
        return S3Presigner.builder()
                .region(Region.of(requireS3(props).region()))
                .credentialsProvider(DefaultCredentialsProvider.builder().build())
                .build();
    }

    @Bean
    StorageService s3StorageService(S3Client s3, S3Presigner presigner, StorageProperties props) {
        StorageProperties.S3 s3Props = requireS3(props);
        return new S3StorageService(s3, presigner, s3Props.bucket(), s3Props.presignTtl());
    }

    /** Fail at startup with a clear message instead of at the first upload. */
    private static StorageProperties.S3 requireS3(StorageProperties props) {
        StorageProperties.S3 s3 = props.s3();
        if (s3 == null || isBlank(s3.bucket()) || isBlank(s3.region()) || s3.presignTtl() == null) {
            throw new IllegalStateException(
                    "app.storage.type=s3 needs app.storage.s3.bucket (env S3_BUCKET), region (AWS_REGION) and presign-ttl");
        }
        return s3;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank() || s.startsWith("${");
    }
}

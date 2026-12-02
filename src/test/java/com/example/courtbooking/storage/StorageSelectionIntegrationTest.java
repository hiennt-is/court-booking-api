package com.example.courtbooking.storage;

import com.example.courtbooking.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * app.storage.type=s3 must give exactly one StorageService, the S3 one, and must NOT create the
 * local-disk service or the /uploads/** handler. (Creating AWS clients makes no network call,
 * so no AWS account is needed here.)
 */
@SpringBootTest(properties = {
        "app.storage.type=s3",
        "app.storage.s3.bucket=court-images-test",
        "app.storage.s3.region=ap-southeast-1"
})
@Import(TestcontainersConfiguration.class)
class StorageSelectionIntegrationTest {

    @Autowired StorageService storageService;
    @Autowired ApplicationContext context;

    @Test
    void s3TypeWiresS3StorageAndNoLocalStorage() {
        assertThat(storageService).isInstanceOf(S3StorageService.class);
        assertThat(context.getBeanNamesForType(LocalStorageService.class)).isEmpty();
        assertThat(context.getBeanNamesForType(LocalStorageWebConfig.class)).isEmpty();
    }
}

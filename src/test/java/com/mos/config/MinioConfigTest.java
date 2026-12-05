package com.mos.config;

import com.mos.testsupport.SliceTest;
import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SliceTest
class MinioConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(MinioConfig.class)
            .withPropertyValues(
                    "mos.minio.enabled=false",
                    "mos.minio.url=http://minio.internal:9000",
                    "mos.minio.upload-url=https://upload.example.com",
                    "mos.minio.access-key=mos-access",
                    "mos.minio.secret-key=mos-secret",
                    "mos.minio.bucket=mos-upload",
                    "mos.minio.region=ap-east-1",
                    "mos.minio.connect-timeout=12s",
                    "mos.minio.write-timeout=45s",
                    "mos.minio.read-timeout=50s"
            );

    @Test
    void injectsAllPropertiesDynamicallyAndSkipsBeansWhenDisabled() {
        contextRunner.run(context -> {
            assertTrue(context.containsBean("minioConfig"));
            assertFalse(context.containsBean("minioClient"));
            assertFalse(context.containsBean("minioUploadClient"));

            MinioConfig minioConfig = context.getBean(MinioConfig.class);
            assertEquals("http://minio.internal:9000", minioConfig.getUrl());
            assertEquals("https://upload.example.com", minioConfig.getUploadUrl());
            assertEquals("mos-access", minioConfig.getAccessKey());
            assertEquals("mos-secret", minioConfig.getSecretKey());
            assertEquals("mos-upload", minioConfig.getBucket());
            assertEquals("ap-east-1", minioConfig.getRegion());
            assertEquals(Duration.ofSeconds(12), minioConfig.getConnectTimeout());
            assertEquals(Duration.ofSeconds(45), minioConfig.getWriteTimeout());
            assertEquals(Duration.ofSeconds(50), minioConfig.getReadTimeout());
        });
    }

    @Test
    void registersTwoDistinctClientsWhenEnabled() {
        contextRunner.withPropertyValues("mos.minio.enabled=true")
                .run(context -> {
                    assertTrue(context.containsBean("minioClient"));
                    assertTrue(context.containsBean("minioUploadClient"));

                    MinioClient internalClient = context.getBean("minioClient", MinioClient.class);
                    MinioClient uploadClient = context.getBean("minioUploadClient", MinioClient.class);
                    MinioClient primaryClient = context.getBean(MinioClient.class);

                    assertNotNull(internalClient);
                    assertNotNull(uploadClient);
                    assertNotSame(internalClient, uploadClient);
                    assertEquals(internalClient, primaryClient);
                });
    }

    @Test
    void rejectsInvalidDynamicProperties() {
        MinioConfig blankUrl = validBaseConfig();
        blankUrl.setUrl(" ");
        assertParamsError(blankUrl);

        MinioConfig invalidScheme = validBaseConfig();
        invalidScheme.setUploadUrl("ftp://127.0.0.1:9000");
        assertParamsError(invalidScheme);

        MinioConfig missingHost = validBaseConfig();
        missingHost.setUrl("http:///missing-host");
        assertParamsError(missingHost);

        MinioConfig blankAccessKey = validBaseConfig();
        blankAccessKey.setAccessKey(" ");
        assertParamsError(blankAccessKey);

        MinioConfig blankSecretKey = validBaseConfig();
        blankSecretKey.setSecretKey("");
        assertParamsError(blankSecretKey);

        MinioConfig blankBucket = validBaseConfig();
        blankBucket.setBucket(" ");
        assertParamsError(blankBucket);

        MinioConfig blankRegion = validBaseConfig();
        blankRegion.setRegion(" ");
        assertParamsError(blankRegion);

        MinioConfig zeroTimeout = validBaseConfig();
        zeroTimeout.setConnectTimeout(Duration.ZERO);
        assertParamsError(zeroTimeout);

        MinioConfig negativeTimeout = validBaseConfig();
        negativeTimeout.setReadTimeout(Duration.ofSeconds(-1));
        assertParamsError(negativeTimeout);
    }

    private void assertParamsError(MinioConfig config) {
        BusinessException ex = assertThrows(BusinessException.class, config::validateProperties);
        assertEquals(ErrorCode.PARAMS_ERROR.getCode(), ex.getCode());
    }

    private MinioConfig validBaseConfig() {
        MinioConfig config = new MinioConfig();
        config.setUrl("http://127.0.0.1:9000");
        config.setUploadUrl("http://127.0.0.1:9000");
        config.setAccessKey("mosadmin");
        config.setSecretKey("test-secret");
        config.setBucket("mos-upload");
        config.setRegion("us-east-1");
        config.setConnectTimeout(Duration.ofSeconds(10));
        config.setWriteTimeout(Duration.ofSeconds(60));
        config.setReadTimeout(Duration.ofSeconds(60));
        return config;
    }
}

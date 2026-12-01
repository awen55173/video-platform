package com.mos.config;

import com.mos.common.BusinessException;
import com.mos.common.ErrorCode;
import com.mos.common.ThrowUtils;
import io.minio.MinioClient;
import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;

/**
 * MinIO 对象存储客户端配置，所有连接参数均从配置文件动态注入
 */
@Data
@Configuration
public class MinioConfig {

    @Value("${mos.minio.url}")
    private String url;

    @Value("${mos.minio.upload-url}")
    private String uploadUrl;

    @Value("${mos.minio.access-key}")
    private String accessKey;

    @Value("${mos.minio.secret-key}")
    private String secretKey;

    @Value("${mos.minio.bucket}")
    private String bucket;

    @Value("${mos.minio.region}")
    private String region;

    @Value("${mos.minio.connect-timeout}")
    private Duration connectTimeout;

    @Value("${mos.minio.write-timeout}")
    private Duration writeTimeout;

    @Value("${mos.minio.read-timeout}")
    private Duration readTimeout;

    /**
     * 校验 MinIO 动态配置合法性
     */
    public void validateProperties() {
        normalizeHttpEndpoint(url, "MinIO 服务地址");
        normalizeHttpEndpoint(uploadUrl, "MinIO 直传地址");
        ThrowUtils.throwIf(accessKey == null || accessKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "MinIO AccessKey 未配置");
        ThrowUtils.throwIf(secretKey == null || secretKey.isBlank(),
                ErrorCode.PARAMS_ERROR, "MinIO SecretKey 未配置");
        ThrowUtils.throwIf(bucket == null || bucket.isBlank(),
                ErrorCode.PARAMS_ERROR, "MinIO Bucket 未配置");
        ThrowUtils.throwIf(region == null || region.isBlank(),
                ErrorCode.PARAMS_ERROR, "MinIO Region 未配置");
        validatePositiveDuration(connectTimeout, "MinIO 连接超时配置非法");
        validatePositiveDuration(writeTimeout, "MinIO 写入超时配置非法");
        validatePositiveDuration(readTimeout, "MinIO 读取超时配置非法");
    }

    /**
     * 按指定端点构建并配置 MinIO 客户端
     */
    public MinioClient buildClient(String rawEndpoint) {
        validateProperties();
        String normalizedEndpoint = normalizeHttpEndpoint(rawEndpoint, "MinIO 目标地址");
        MinioClient client = MinioClient.builder()
                .endpoint(normalizedEndpoint)
                .credentials(accessKey.trim(), secretKey)
                .region(region.trim())
                .build();
        client.setTimeout(
                connectTimeout.toMillis(),
                writeTimeout.toMillis(),
                readTimeout.toMillis()
        );
        return client;
    }

    @Bean("minioClient")
    @Primary
    @ConditionalOnProperty(prefix = "mos.minio", name = "enabled", havingValue = "true", matchIfMissing = true)
    public MinioClient minioClient() {
        return buildClient(url);
    }

    @Bean("minioUploadClient")
    @ConditionalOnProperty(prefix = "mos.minio", name = "enabled", havingValue = "true", matchIfMissing = true)
    public MinioClient minioUploadClient() {
        return buildClient(uploadUrl);
    }

    private void validatePositiveDuration(Duration duration, String message) {
        ThrowUtils.throwIf(duration == null || duration.isZero() || duration.isNegative(),
                ErrorCode.PARAMS_ERROR, message);
    }

    private String normalizeHttpEndpoint(String rawEndpoint, String label) {
        ThrowUtils.throwIf(rawEndpoint == null || rawEndpoint.isBlank(),
                ErrorCode.PARAMS_ERROR, label + "未配置");
        String trimmed = rawEndpoint.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, label + "格式非法");
        }
        String scheme = uri.getScheme();
        ThrowUtils.throwIf(scheme == null, ErrorCode.PARAMS_ERROR, label + "缺少协议");
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        ThrowUtils.throwIf(!"http".equals(lowerScheme) && !"https".equals(lowerScheme),
                ErrorCode.PARAMS_ERROR, label + "仅支持 http 或 https");
        ThrowUtils.throwIf(uri.getHost() == null || uri.getHost().isBlank(),
                ErrorCode.PARAMS_ERROR, label + "缺少主机名");
        return trimmed;
    }
}

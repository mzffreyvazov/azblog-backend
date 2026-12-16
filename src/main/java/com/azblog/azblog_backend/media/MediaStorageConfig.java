package com.azblog.azblog_backend.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

@Configuration
public class MediaStorageConfig {

    private static final Logger log = LoggerFactory.getLogger(MediaStorageConfig.class);

    @Bean
    public MediaStorage mediaStorage(MediaProperties properties) {
        MediaProperties.S3 s3 = properties.getS3();
        if (!s3.isEnabled()) {
            log.info("MediaStorage: using local filesystem directory '{}'", properties.getStorageDir());
            return new LocalFileMediaStorage(properties);
        }

        Region region = Region.of(s3.getRegion());
        S3ClientBuilder builder = S3Client.builder().region(region);
        S3Presigner.Builder presignerBuilder = S3Presigner.builder().region(region);

        if (!s3.getAccessKeyId().isBlank() && !s3.getSecretAccessKey().isBlank()) {
            StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(s3.getAccessKeyId(), s3.getSecretAccessKey())
            );
            builder.credentialsProvider(credentials);
            presignerBuilder.credentialsProvider(credentials);
        }

        if (!s3.getEndpoint().isBlank()) {
            URI endpoint = URI.create(s3.getEndpoint());
            S3Configuration pathStyle = S3Configuration.builder()
                    .pathStyleAccessEnabled(true)
                    .build();
            builder.endpointOverride(endpoint).serviceConfiguration(pathStyle);
            presignerBuilder.endpointOverride(endpoint).serviceConfiguration(pathStyle);
        }

        log.info("MediaStorage: using S3 bucket '{}' (region='{}', prefix='{}') with direct presigned redirects",
                s3.getBucket(), s3.getRegion(), s3.getKeyPrefix());
        return new S3MediaStorage(builder.build(), presignerBuilder.build(), s3.getBucket(), s3.getKeyPrefix());
    }
}

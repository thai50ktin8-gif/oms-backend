package com.rikkei.oms.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;

import java.net.URI;

@Configuration
@EnableConfigurationProperties(AwsProperties.class)
public class AwsConfig {

    @Bean(destroyMethod = "close")
    public S3Client s3Client(AwsProperties awsProperties) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(awsProperties.region()))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(awsProperties.s3().pathStyleAccessEnabled())
                        .build());

        if (StringUtils.hasText(awsProperties.endpointOverride())) {
            builder.endpointOverride(URI.create(awsProperties.endpointOverride()));
        }

        return builder.build();
    }

    @Bean(destroyMethod = "close")
    public SqsClient sqsClient(AwsProperties awsProperties) {
        SqsClientBuilder builder = SqsClient.builder()
                .region(Region.of(awsProperties.region()))
                .credentialsProvider(DefaultCredentialsProvider.create());

        if (StringUtils.hasText(awsProperties.endpointOverride())) {
            builder.endpointOverride(URI.create(awsProperties.endpointOverride()));
        }

        return builder.build();
    }
}

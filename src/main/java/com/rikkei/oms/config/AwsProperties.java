package com.rikkei.oms.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "aws")
public record AwsProperties(
        String region,
        String endpointOverride,
        S3Properties s3,
        SqsProperties sqs
) {
    public record S3Properties(
            String invoiceBucket,
            boolean pathStyleAccessEnabled
    ) {}

    public record SqsProperties(
            String orderEventsQueueUrl,
            int waitTimeSeconds,
            int maxNumberOfMessages
    ) {}
}

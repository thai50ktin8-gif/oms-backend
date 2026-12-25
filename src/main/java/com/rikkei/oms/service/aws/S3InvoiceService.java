package com.rikkei.oms.service.aws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rikkei.oms.config.AwsProperties;
import com.rikkei.oms.event.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class S3InvoiceService {

    private final S3Client s3Client;
    private final AwsProperties awsProperties;
    private final ObjectMapper objectMapper;

    public String uploadInvoice(OrderCreatedEvent event) {
        String datePrefix = event.createdAt().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
        String s3Key = String.format("invoices/%s/order-%d.json", datePrefix, event.orderId());

        String invoiceJson = buildInvoiceJson(event);

        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(awsProperties.s3().invoiceBucket())
                .key(s3Key)
                .contentType("application/json")
                .build();

        s3Client.putObject(putRequest, RequestBody.fromString(invoiceJson, StandardCharsets.UTF_8));

        log.info("[S3] Uploaded invoice for orderId={} to s3://{}/{}",
                event.orderId(), awsProperties.s3().invoiceBucket(), s3Key);

        return s3Key;
    }

    private String buildInvoiceJson(OrderCreatedEvent event) {
        Map<String, Object> invoicePayload = Map.of(
                "invoiceNumber", "INV-" + event.orderId(),
                "orderId", event.orderId(),
                "customerId", event.customerId(),
                "status", event.status(),
                "totalAmount", event.totalAmount(),
                "issuedAt", event.createdAt().toString()
        );
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(invoicePayload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize invoice JSON for orderId=" + event.orderId(), e);
        }
    }
}

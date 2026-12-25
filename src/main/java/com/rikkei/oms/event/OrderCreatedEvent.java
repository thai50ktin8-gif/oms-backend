package com.rikkei.oms.event;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record OrderCreatedEvent(
        Long orderId,
        Long customerId,
        String status,
        BigDecimal totalAmount,
        LocalDateTime createdAt,
        String invoiceS3Key
) {
    public OrderCreatedEvent withInvoiceS3Key(String s3Key) {
        return new OrderCreatedEvent(orderId, customerId, status, totalAmount, createdAt, s3Key);
    }
}

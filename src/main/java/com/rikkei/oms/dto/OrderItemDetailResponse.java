package com.rikkei.oms.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Immutable record representing a single line item in an order response.
 * 
 * This record captures the details of a product purchased in an order,
 * including historical unit price at the time of order creation and
 * the quantity ordered. This ensures price immutability and historical
 * accuracy in order details retrieval.
 * 
 * **Validates: Requirements 4.4**
 * 
 * @param id The unique identifier for this order item
 * @param productId The ID of the product ordered
 * @param productName The name of the product at order creation time
 * @param quantity The quantity of the product ordered
 * @param unitPrice The unit price of the product at order creation time
 * @param createdAt The timestamp when this order item was created
 */
public record OrderItemDetailResponse(
    Long id,
    Long productId,
    String productName,
    Integer quantity,
    BigDecimal unitPrice,
    LocalDateTime createdAt
) {}

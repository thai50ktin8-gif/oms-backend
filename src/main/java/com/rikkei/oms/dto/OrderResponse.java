package com.rikkei.oms.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Immutable record representing the basic order information in API responses.
 * 
 * This record provides the essential details of an order without nested items,
 * suitable for list operations or when detailed items information is not required.
 * For comprehensive order details including items, use OrderDetailsResponse instead.
 * 
 * **Validates: Requirements 4.2, 4.5**
 * 
 * @param id The unique identifier of the order
 * @param customerId The ID of the customer who placed the order
 * @param status The current status of the order (PENDING, CONFIRMED, SHIPPED, DELIVERED, CANCELLED)
 * @param totalAmount The total monetary amount for the order (sum of unit_price × quantity for all items)
 * @param createdAt The timestamp when the order was created
 * @param updatedAt The timestamp when the order was last updated
 */
public record OrderResponse(
    Long id,
    Long customerId,
    String status,
    BigDecimal totalAmount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {}

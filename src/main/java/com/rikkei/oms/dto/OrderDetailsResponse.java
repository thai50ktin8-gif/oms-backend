package com.rikkei.oms.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Immutable record representing comprehensive order details with nested items in API responses.
 * 
 * This record extends the basic order information (via composition) with a complete list
 * of ordered items. Each item includes product details, quantity, and historical unit price
 * captured at order creation time. This record is used for detailed order retrieval endpoints
 * where complete order information including all line items is required.
 * 
 * The nested OrderItemDetailResponse records ensure that client receives complete order
 * visibility including customer information (via CustomerResponse when needed), all products
 * ordered (with names and historical pricing), quantities, and total amount calculation.
 * 
 * **Validates: Requirements 4.2, 4.3, 4.4, 4.5**
 * 
 * @param id The unique identifier of the order
 * @param customerId The ID of the customer who placed the order
 * @param status The current status of the order (PENDING, CONFIRMED, SHIPPED, DELIVERED, CANCELLED)
 * @param totalAmount The total monetary amount for the order (sum of unit_price × quantity for all items)
 * @param createdAt The timestamp when the order was created
 * @param updatedAt The timestamp when the order was last updated
 * @param items List of OrderItemDetailResponse records representing each line item in the order
 * @param customer The customer information associated with this order (optional, may be populated by service layer)
 */
public record OrderDetailsResponse(
    Long id,
    Long customerId,
    String status,
    BigDecimal totalAmount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    List<OrderItemDetailResponse> items,
    CustomerResponse customer
) {}

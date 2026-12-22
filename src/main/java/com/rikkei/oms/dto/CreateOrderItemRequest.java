package com.rikkei.oms.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * DTO for creating a single order item in an order request.
 *
 * <p>This record represents a single line item in an order, containing the product ID and quantity.
 * All fields are immutable and must be provided by the client.
 *
 * <p><strong>Validates:</strong> Requirements 1.1, 1.2, 1.10, 1.11, 1.12
 */
public record CreateOrderItemRequest(
    @NotNull(message = "ID sản phẩm không được để trống")
    Long productId,

    @NotNull(message = "Số lượng không được để trống")
    @Min(value = 1, message = "Số lượng phải lớn hơn hoặc bằng 1")
    Integer quantity
) {}

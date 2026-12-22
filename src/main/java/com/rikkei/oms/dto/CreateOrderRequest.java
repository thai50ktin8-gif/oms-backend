package com.rikkei.oms.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/**
 * DTO for creating a new order request.
 *
 * <p>This record represents a complete order creation request containing a customer ID and a list of items.
 * The items list is validated using the {@code @Valid} annotation to trigger nested validation on each
 * {@link CreateOrderItemRequest}.
 *
 * <p><strong>Validates:</strong> Requirements 1.1, 1.2, 1.10, 1.11, 1.12
 */
public record CreateOrderRequest(
    @NotNull(message = "ID khách hàng không được để trống")
    Long customerId,

    @NotEmpty(message = "Danh sách sản phẩm không được để trống")
    @Valid
    List<CreateOrderItemRequest> items
) {}

package com.rikkei.oms.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Request DTO for updating order status.
 * Immutable Java record with Jakarta validation annotations.
 * 
 * Requirements: 5.14 (Prevent Invalid Status Values), 5.15 (Prevent Self-Transition)
 */
public record UpdateOrderStatusRequest(
    @NotBlank(message = "Trạng thái không được để trống")
    String status
) {}

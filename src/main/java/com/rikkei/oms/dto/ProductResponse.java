package com.rikkei.oms.dto;

import java.math.BigDecimal;

public record ProductResponse(
    Long id,
    String sku,
    String name,
    BigDecimal price,
    Integer stockQuantity
) {}

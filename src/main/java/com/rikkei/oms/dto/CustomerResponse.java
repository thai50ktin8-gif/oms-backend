package com.rikkei.oms.dto;

public record CustomerResponse(
    Long id,
    String name,
    String email,
    String phone
) {}

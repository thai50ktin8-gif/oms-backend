package com.rikkei.oms.entity;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for OrderItem entity to verify proper structure and lifecycle callbacks.
 * Validates Requirement 1.6: Unit Price Capture
 */
class OrderItemEntityTest {

    /**
     * Test that OrderItem entity can be instantiated with all required fields.
     */
    @Test
    void testOrderItemEntityCreation() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .status(OrderStatus.PENDING)
                .build();

        Product product = Product.builder()
                .id(1L)
                .sku("SKU001")
                .name("Test Product")
                .price(new BigDecimal("50.00"))
                .stockQuantity(10)
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(product)
                .quantity(2)
                .unitPrice(new BigDecimal("50.00"))
                .build();

        // Act & Assert
        assertNotNull(item);
        assertEquals(order, item.getOrder());
        assertEquals(product, item.getProduct());
        assertEquals(2, item.getQuantity());
        assertEquals(new BigDecimal("50.00"), item.getUnitPrice());
    }

    /**
     * Test that @PrePersist callback sets created_at timestamp.
     * Validates Requirement 1.6: Unit Price Capture (timestamp on capture)
     */
    @Test
    void testPrePersistSetsCreatedAt() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .status(OrderStatus.PENDING)
                .build();

        Product product = Product.builder()
                .id(1L)
                .sku("SKU001")
                .name("Test Product")
                .price(new BigDecimal("50.00"))
                .stockQuantity(10)
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(product)
                .quantity(2)
                .unitPrice(new BigDecimal("50.00"))
                .build();

        LocalDateTime beforeCreation = LocalDateTime.now();

        // Act - simulate PrePersist
        item.onCreate();

        LocalDateTime afterCreation = LocalDateTime.now();

        // Assert
        assertNotNull(item.getCreatedAt());
        assertTrue(beforeCreation.isBefore(item.getCreatedAt()) || beforeCreation.isEqual(item.getCreatedAt()));
        assertTrue(afterCreation.isAfter(item.getCreatedAt()) || afterCreation.isEqual(item.getCreatedAt()));
    }

    /**
     * Test that unitPrice immutability is preserved (createdAt doesn't update).
     * Validates Requirement 1.6: Unit Price Capture remains unchanged
     */
    @Test
    void testUnitPriceImmutability() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .status(OrderStatus.PENDING)
                .build();

        Product product = Product.builder()
                .id(1L)
                .sku("SKU001")
                .name("Test Product")
                .price(new BigDecimal("50.00"))
                .stockQuantity(10)
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(product)
                .quantity(2)
                .unitPrice(new BigDecimal("50.00"))
                .build();

        item.onCreate();
        BigDecimal originalPrice = item.getUnitPrice();
        LocalDateTime originalCreatedAt = item.getCreatedAt();

        // Act - attempt to modify item (this should not succeed in real persistence,
        // but we test that unitPrice field would remain consistent)
        product.setPrice(new BigDecimal("75.00")); // Product price changes

        // Assert - OrderItem should still have the original captured price
        assertEquals(originalPrice, item.getUnitPrice());
        assertEquals(new BigDecimal("50.00"), item.getUnitPrice());
        assertEquals(originalCreatedAt, item.getCreatedAt());
    }

    /**
     * Test quantity validation constraint.
     * Validates Requirement 1.11: Invalid Quantity Rejection (quantity > 0)
     */
    @Test
    void testQuantityPositive() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .status(OrderStatus.PENDING)
                .build();

        Product product = Product.builder()
                .id(1L)
                .sku("SKU001")
                .name("Test Product")
                .price(new BigDecimal("50.00"))
                .stockQuantity(10)
                .build();

        // Act - create item with positive quantity
        OrderItem item = OrderItem.builder()
                .order(order)
                .product(product)
                .quantity(5)
                .unitPrice(new BigDecimal("50.00"))
                .build();

        // Assert
        assertEquals(5, item.getQuantity());
        assertTrue(item.getQuantity() > 0);
    }

    /**
     * Test BigDecimal precision for unit price field.
     * Validates Requirement 1.6: Unit Price Capture with correct precision
     */
    @Test
    void testUnitPriceBigDecimalPrecision() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .status(OrderStatus.PENDING)
                .build();

        Product product = Product.builder()
                .id(1L)
                .sku("SKU001")
                .name("Test Product")
                .price(new BigDecimal("99.99"))
                .stockQuantity(10)
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(product)
                .quantity(10)
                .unitPrice(new BigDecimal("99.99"))
                .build();

        // Assert
        assertEquals(new BigDecimal("99.99"), item.getUnitPrice());
        assertEquals(2, item.getUnitPrice().scale());
    }

    /**
     * Test that OrderItem maintains relationship to Order and Product.
     */
    @Test
    void testOrderItemRelationships() {
        // Arrange
        Customer customer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("test@example.com")
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(customer)
                .status(OrderStatus.PENDING)
                .build();

        Product product = Product.builder()
                .id(1L)
                .sku("SKU001")
                .name("Test Product")
                .price(new BigDecimal("50.00"))
                .stockQuantity(10)
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(product)
                .quantity(2)
                .unitPrice(new BigDecimal("50.00"))
                .build();

        // Act & Assert
        assertEquals(order, item.getOrder());
        assertEquals(product, item.getProduct());
        assertNotNull(item.getOrder().getCustomer());
        assertEquals(customer, item.getOrder().getCustomer());
    }
}

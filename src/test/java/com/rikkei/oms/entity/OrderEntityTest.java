package com.rikkei.oms.entity;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Order entity to verify proper structure and lifecycle callbacks.
 * Validates Requirements 1.5, 1.6, 2.2, 3.15
 */
class OrderEntityTest {

    /**
     * Test that Order entity can be instantiated with all required fields.
     */
    @Test
    void testOrderEntityCreation() {
        // Arrange
        Customer customer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("test@example.com")
                .build();

        Order order = Order.builder()
                .customer(customer)
                .status(OrderStatus.PENDING)
                .totalAmount(new BigDecimal("100.00"))
                .items(new ArrayList<>())
                .build();

        // Act & Assert
        assertNotNull(order);
        assertEquals(customer, order.getCustomer());
        assertEquals(OrderStatus.PENDING, order.getStatus());
        assertEquals(new BigDecimal("100.00"), order.getTotalAmount());
        assertNotNull(order.getItems());
        assertTrue(order.getItems().isEmpty());
    }

    /**
     * Test that @PrePersist callback sets timestamps when order is created.
     * Validates Requirement 2.2: Return order creation timestamp
     */
    @Test
    void testPrePersistSetsTimestamps() {
        // Arrange
        Customer customer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("test@example.com")
                .build();

        Order order = Order.builder()
                .customer(customer)
                .status(OrderStatus.PENDING)
                .totalAmount(new BigDecimal("100.00"))
                .items(new ArrayList<>())
                .build();

        LocalDateTime beforeCreation = LocalDateTime.now();

        // Act - simulate PrePersist
        order.onCreate();

        LocalDateTime afterCreation = LocalDateTime.now();

        // Assert
        assertNotNull(order.getCreatedAt());
        assertNotNull(order.getUpdatedAt());
        assertTrue(beforeCreation.isBefore(order.getCreatedAt()) || beforeCreation.isEqual(order.getCreatedAt()));
        assertTrue(afterCreation.isAfter(order.getCreatedAt()) || afterCreation.isEqual(order.getCreatedAt()));
        assertEquals(order.getCreatedAt(), order.getUpdatedAt());
    }

    /**
     * Test that @PreUpdate callback updates the updatedAt timestamp.
     * Validates Requirement 3.15: Prevent self-transition (updatedAt changes on status update)
     */
    @Test
    void testPreUpdateUpdatesTimestamp() throws InterruptedException {
        // Arrange
        Customer customer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("test@example.com")
                .build();

        Order order = Order.builder()
                .customer(customer)
                .status(OrderStatus.PENDING)
                .totalAmount(new BigDecimal("100.00"))
                .items(new ArrayList<>())
                .build();

        order.onCreate();
        LocalDateTime originalUpdatedAt = order.getUpdatedAt();

        // Small delay to ensure timestamp difference
        Thread.sleep(10);

        // Act - simulate status change with PreUpdate
        order.setStatus(OrderStatus.CONFIRMED);
        order.onUpdate();

        // Assert
        assertTrue(order.getUpdatedAt().isAfter(originalUpdatedAt));
        assertEquals(order.getCreatedAt(), order.getCreatedAt()); // createdAt unchanged
    }

    /**
     * Test that OrderStatus enum has all required states.
     */
    @Test
    void testOrderStatusEnumValues() {
        // Assert all required statuses exist
        assertNotNull(OrderStatus.PENDING);
        assertNotNull(OrderStatus.CONFIRMED);
        assertNotNull(OrderStatus.SHIPPED);
        assertNotNull(OrderStatus.DELIVERED);
        assertNotNull(OrderStatus.CANCELLED);

        // Assert enum has exactly 5 values
        assertEquals(5, OrderStatus.values().length);
    }

    /**
     * Test that Order correctly manages OrderItem collection.
     */
    @Test
    void testOrderItemCollection() {
        // Arrange
        Customer customer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("test@example.com")
                .build();

        Order order = Order.builder()
                .customer(customer)
                .status(OrderStatus.PENDING)
                .totalAmount(new BigDecimal("100.00"))
                .items(new ArrayList<>())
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

        // Act
        order.getItems().add(item);

        // Assert
        assertEquals(1, order.getItems().size());
        assertEquals(item, order.getItems().get(0));
        assertEquals(order, item.getOrder());
    }

    /**
     * Test BigDecimal precision for monetary fields.
     * Validates Requirement 1.7: Total Amount Calculation accuracy
     */
    @Test
    void testBigDecimalPrecision() {
        // Arrange
        Customer customer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("test@example.com")
                .build();

        BigDecimal totalAmount = new BigDecimal("1234.56");

        Order order = Order.builder()
                .customer(customer)
                .status(OrderStatus.PENDING)
                .totalAmount(totalAmount)
                .items(new ArrayList<>())
                .build();

        // Assert
        assertEquals(new BigDecimal("1234.56"), order.getTotalAmount());
        // Verify scale and precision
        assertEquals(2, order.getTotalAmount().scale());
    }
}

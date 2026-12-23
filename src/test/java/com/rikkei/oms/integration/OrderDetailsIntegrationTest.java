package com.rikkei.oms.integration;

import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.entity.Customer;
import com.rikkei.oms.entity.Product;
import com.rikkei.oms.exception.EntityNotFoundException;
import com.rikkei.oms.repository.CustomerRepository;
import com.rikkei.oms.repository.OrderRepository;
import com.rikkei.oms.repository.ProductRepository;
import com.rikkei.oms.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for order details retrieval with historical price immutability.
 * 
 * This test class covers Task 4.4 requirements:
 * 1. Successful retrieval of order details with multiple products
 * 2. Verification of LazyInitializationException prevention (outside transaction)
 * 3. Historical price immutability after product price updates
 * 4. Order not found scenario
 * 
 * <p><strong>Test Isolation:</strong>
 * - NO @Transactional annotation on class or test methods
 * - Each test method starts with clean database via @BeforeEach
 * - Data is committed to PostgreSQL (not rolled back after test)
 * - Allows verification of actual database state changes
 * - Demonstrates that lazy loading works outside transaction context
 * 
 * <p><strong>Data Cleanup Order:</strong>
 * Foreign key constraints require cleanup in this order:
 * 1. orderRepository.deleteAll() - delete orders (and cascaded order items)
 * 2. productRepository.deleteAll() - delete products
 * 3. customerRepository.deleteAll() - delete customers
 * 
 * @see AbstractIntegrationTest for PostgreSQL container and Spring Boot setup
 * @see Requirements 2.1-2.6, 4.1, 4.2, 4.3, 4.4
 */
public class OrderDetailsIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CustomerRepository customerRepository;

    /**
     * Setup method called before each test method.
     * 
     * <p><strong>Data Cleanup:</strong>
     * Cleans up all database data in correct order (respecting foreign key constraints):
     * 1. Delete all orders (cascades to order items due to @OneToMany cascade)
     * 2. Delete all products (safe after orders are deleted)
     * 3. Delete all customers (safe after orders are deleted)
     * 
     * <p><strong>Test Data:</strong>
     * Creates a fresh customer and two products for use in tests:
     * - Customer: "Alice Smith" with email "alice@example.com"
     * - Product 1: "Monitor" with price 500, stock 10
     * - Product 2: "Keyboard" with price 100, stock 20
     * 
     * This ensures each test starts with a known, clean state.
     */
    @BeforeEach
    void setUp() {
        // Clean up data in correct order (respecting foreign key constraints)
        // Delete orders first (they reference products and customers)
        orderRepository.deleteAll();
        // Then delete products (safe after orders are deleted)
        productRepository.deleteAll();
        // Finally delete customers (safe after orders are deleted)
        customerRepository.deleteAll();

        // Create test data: customer and products
        Customer customer = Customer.builder()
                .name("Alice Smith")
                .email("alice@example.com")
                .phone("0987654321")
                .build();
        customerRepository.save(customer);

        Product monitor = Product.builder()
                .sku("MONITOR-001")
                .name("Monitor")
                .price(BigDecimal.valueOf(500))
                .stockQuantity(10)
                .build();
        productRepository.save(monitor);

        Product keyboard = Product.builder()
                .sku("KEYBOARD-001")
                .name("Keyboard")
                .price(BigDecimal.valueOf(100))
                .stockQuantity(20)
                .build();
        productRepository.save(keyboard);
    }

    /**
     * Test Case 1: Successful retrieval of order details with multiple products.
     * 
     * <p><strong>Scenario:</strong>
     * - Customer orders 2 Monitors and 3 Keyboards
     * - Expected: Order saved and retrievable with all nested data
     * 
     * <p><strong>Verifications:</strong>
     * 1. orderService.getOrderDetails(orderId) returns complete OrderDetailsResponse
     * 2. Customer information is fully populated (id, name, email, phone)
     * 3. Order items list contains 2 items (Monitor, Keyboard) with correct quantities
     * 4. Each item has product name, unitPrice (captured at order creation), and quantity
     * 5. totalAmount matches sum calculation: (2 * 500) + (3 * 100) = 1300
     * 6. No LazyInitializationException occurs (lazy loading works outside @Transactional context)
     * 
     * @see Requirements 2.1, 2.2, 2.3, 2.4, 4.1, 4.2, 4.3, 4.4
     */
    @Test
    @DisplayName("Test 1: Successful order details retrieval with multiple products - verify no LazyInitializationException")
    void testGetOrderDetailsSuccessfully() {
        // Arrange: Create an order
        Long customerId = customerRepository.findAll().get(0).getId();
        Long monitorId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Monitor"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();
        Long keyboardId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Keyboard"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();

        CreateOrderRequest request = new CreateOrderRequest(
                customerId,
                List.of(
                        new CreateOrderItemRequest(monitorId, 2),
                        new CreateOrderItemRequest(keyboardId, 3)
                )
        );

        String idempotencyKey = "test-order-details-001";
        var orderResponse = orderService.createOrder(request, idempotencyKey);
        Long orderId = orderResponse.id();

        // Act: Retrieve order details OUTSIDE @Transactional context
        // This simulates real-world API call where transaction is not active
        // and verifies that lazy loading does NOT cause LazyInitializationException
        var orderDetails = orderService.getOrderDetails(orderId);

        // Assert: Verify order basic information
        assertThat(orderDetails.id()).isEqualTo(orderId);
        assertThat(orderDetails.customerId()).isEqualTo(customerId);
        assertThat(orderDetails.status()).isEqualTo("PENDING");
        assertThat(orderDetails.totalAmount()).isEqualByComparingTo(BigDecimal.valueOf(1300));

        // Assert: Verify customer information is fully populated (lazy loaded)
        assertThat(orderDetails.customer()).isNotNull();
        assertThat(orderDetails.customer().id()).isEqualTo(customerId);
        assertThat(orderDetails.customer().name()).isEqualTo("Alice Smith");
        assertThat(orderDetails.customer().email()).isEqualTo("alice@example.com");
        assertThat(orderDetails.customer().phone()).isEqualTo("0987654321");

        // Assert: Verify order items list
        assertThat(orderDetails.items()).hasSize(2);

        // Verify Monitor item
        var monitorItem = orderDetails.items().stream()
                .filter(item -> item.productName().equals("Monitor"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Monitor item not found"));

        assertThat(monitorItem.productId()).isEqualTo(monitorId);
        assertThat(monitorItem.quantity()).isEqualTo(2);
        assertThat(monitorItem.unitPrice()).isEqualByComparingTo(BigDecimal.valueOf(500));
        assertThat(monitorItem.id()).isNotNull();
        assertThat(monitorItem.createdAt()).isNotNull();

        // Verify Keyboard item
        var keyboardItem = orderDetails.items().stream()
                .filter(item -> item.productName().equals("Keyboard"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Keyboard item not found"));

        assertThat(keyboardItem.productId()).isEqualTo(keyboardId);
        assertThat(keyboardItem.quantity()).isEqualTo(3);
        assertThat(keyboardItem.unitPrice()).isEqualByComparingTo(BigDecimal.valueOf(100));
        assertThat(keyboardItem.id()).isNotNull();
        assertThat(keyboardItem.createdAt()).isNotNull();

        // Assert: Verify timestamps are set
        assertThat(orderDetails.createdAt()).isNotNull();
        assertThat(orderDetails.updatedAt()).isNotNull();
    }

    /**
     * Test Case 2: Historical price immutability after product price update.
     * 
     * <p><strong>Scenario:</strong>
     * - Create order when Monitor costs 500 and Keyboard costs 100
     * - Update Monitor price to 600 and Keyboard price to 120 in database
     * - Retrieve order details and verify historical prices are unchanged
     * - Expected: unitPrice in order items remains 500 and 100 (not 600 and 120)
     * 
     * <p><strong>Verifications:</strong>
     * 1. Order retrieved successfully with original prices (500, 100)
     * 2. Product prices in database are updated (600, 120)
     * 3. Order item unitPrice remains unchanged (proves historical price capture at creation time)
     * 4. totalAmount calculation remains unchanged (1300, based on original prices)
     * 5. This demonstrates price immutability: order reflects prices at creation time, not current
     * 
     * @see Requirements 2.4, 2.5, 4.1, 4.2, 4.3, 4.4
     */
    @Test
    @DisplayName("Test 2: Historical price immutability - verify order prices not affected by product price updates")
    void testHistoricalPriceImmutability() {
        // Arrange: Create an order
        Long customerId = customerRepository.findAll().get(0).getId();
        Long monitorId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Monitor"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();
        Long keyboardId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Keyboard"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();

        CreateOrderRequest request = new CreateOrderRequest(
                customerId,
                List.of(
                        new CreateOrderItemRequest(monitorId, 1),
                        new CreateOrderItemRequest(keyboardId, 1)
                )
        );

        String idempotencyKey = "test-order-price-immutability-001";
        var orderResponse = orderService.createOrder(request, idempotencyKey);
        Long orderId = orderResponse.id();

        // Verify: Initial order has correct prices (500 + 100 = 600)
        var orderDetailsBeforeUpdate = orderService.getOrderDetails(orderId);
        assertThat(orderDetailsBeforeUpdate.totalAmount()).isEqualByComparingTo(BigDecimal.valueOf(600));

        var monitorItemBefore = orderDetailsBeforeUpdate.items().stream()
                .filter(item -> item.productName().equals("Monitor"))
                .findFirst()
                .orElseThrow();
        assertThat(monitorItemBefore.unitPrice()).isEqualByComparingTo(BigDecimal.valueOf(500));

        var keyboardItemBefore = orderDetailsBeforeUpdate.items().stream()
                .filter(item -> item.productName().equals("Keyboard"))
                .findFirst()
                .orElseThrow();
        assertThat(keyboardItemBefore.unitPrice()).isEqualByComparingTo(BigDecimal.valueOf(100));

        // Act: Update product prices in database
        Product monitor = productRepository.findById(monitorId).orElseThrow();
        monitor.setPrice(BigDecimal.valueOf(600));  // Increase from 500 to 600
        productRepository.save(monitor);

        Product keyboard = productRepository.findById(keyboardId).orElseThrow();
        keyboard.setPrice(BigDecimal.valueOf(120));  // Increase from 100 to 120
        productRepository.save(keyboard);

        // Verify: Product prices in database are updated
        Product updatedMonitor = productRepository.findById(monitorId).orElseThrow();
        assertThat(updatedMonitor.getPrice()).isEqualByComparingTo(BigDecimal.valueOf(600));

        Product updatedKeyboard = productRepository.findById(keyboardId).orElseThrow();
        assertThat(updatedKeyboard.getPrice()).isEqualByComparingTo(BigDecimal.valueOf(120));

        // Act: Retrieve order details again
        var orderDetailsAfterUpdate = orderService.getOrderDetails(orderId);

        // Assert: Verify historical prices are UNCHANGED (not affected by product price updates)
        assertThat(orderDetailsAfterUpdate.totalAmount())
                .as("totalAmount should remain unchanged at 600 (1 * 500 + 1 * 100), not 720 (1 * 600 + 1 * 120)")
                .isEqualByComparingTo(BigDecimal.valueOf(600));

        var monitorItemAfter = orderDetailsAfterUpdate.items().stream()
                .filter(item -> item.productName().equals("Monitor"))
                .findFirst()
                .orElseThrow();
        assertThat(monitorItemAfter.unitPrice())
                .as("Monitor unitPrice should remain 500 (captured at order creation), not 600 (current product price)")
                .isEqualByComparingTo(BigDecimal.valueOf(500));

        var keyboardItemAfter = orderDetailsAfterUpdate.items().stream()
                .filter(item -> item.productName().equals("Keyboard"))
                .findFirst()
                .orElseThrow();
        assertThat(keyboardItemAfter.unitPrice())
                .as("Keyboard unitPrice should remain 100 (captured at order creation), not 120 (current product price)")
                .isEqualByComparingTo(BigDecimal.valueOf(100));

        // Assert: Timestamps remain unchanged (no order modification occurred)
        assertThat(orderDetailsAfterUpdate.updatedAt())
                .isEqualTo(orderDetailsBeforeUpdate.updatedAt());
    }

    /**
     * Test Case 3: Order not found scenario.
     * 
     * <p><strong>Scenario:</strong>
     * - Attempt to retrieve order with non-existent orderId
     * - Expected: EntityNotFoundException is thrown
     * 
     * <p><strong>Verifications:</strong>
     * 1. EntityNotFoundException is thrown when order not found
     * 2. Exception message contains the requested order ID
     * 3. No unexpected exceptions are thrown
     * 
     * @see Requirements 2.1, 4.1, 4.2, 4.3, 4.4
     */
    @Test
    @DisplayName("Test 3: Order not found - verify EntityNotFoundException is thrown")
    void testGetOrderDetailsNotFound() {
        // Arrange: Use non-existent order ID
        Long nonExistentOrderId = 99999L;

        // Act & Assert: Should throw EntityNotFoundException
        EntityNotFoundException exception = assertThrows(
                EntityNotFoundException.class,
                () -> orderService.getOrderDetails(nonExistentOrderId),
                "Expected EntityNotFoundException for non-existent order"
        );

        // Assert: Verify exception message contains order ID
        assertThat(exception.getMessage())
                .contains("99999")
                .contains("Không tìm thấy đơn hàng");
    }
}

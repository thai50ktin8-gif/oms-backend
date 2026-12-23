package com.rikkei.oms.integration;

import com.rikkei.oms.entity.Customer;
import com.rikkei.oms.entity.Order;
import com.rikkei.oms.entity.OrderItem;
import com.rikkei.oms.entity.OrderStatus;
import com.rikkei.oms.entity.Product;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for Order Status Update functionality.
 * 
 * Tests the complete order status lifecycle with PostgreSQL database persistence:
 * 1. Full status lifecycle: PENDING → CONFIRMED → SHIPPED → DELIVERED
 * 2. Order cancellation with stock restoration from PENDING and CONFIRMED states
 * 3. Invalid state transition prevention (e.g., SHIPPED → CANCELLED, DELIVERED → CANCELLED)
 * 4. Database persistence and stock quantity consistency
 * 
 * <p><strong>Test Strategy:</strong>
 * Uses Singleton PostgreSQL container from AbstractIntegrationTest.
 * No @Transactional on test class/methods (per coding-standards.md).
 * Data cleanup happens in @BeforeEach in foreign-key dependency order:
 * 1. Delete all orders (cascade deletes order_items)
 * 2. Delete all products
 * 3. Delete all customers
 * 
 * <p><strong>Verification Pattern:</strong>
 * Each test follows: Create → Update → Query DB → Assert
 * After each status update, re-queries database to verify persistence:
 * - For cancellations: verify stock was restored by querying product table
 * - For other transitions: verify status was persisted correctly
 * 
 * @see AbstractIntegrationTest for PostgreSQL container setup
 * @see Requirements 3.1-3.16, 5.1-5.6
 */
@DisplayName("Update Order Status Integration Tests")
public class UpdateOrderStatusIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private ProductRepository productRepository;

    // Test data: Reusable across test methods
    private Customer testCustomer;
    private Product testProductA;
    private Product testProductB;

    /**
     * Setup test data before each test method.
     * 
     * Creates fresh test data to ensure test isolation:
     * - 1 customer
     * - 2 products with predefined stock quantities
     * 
     * <p><strong>Data Cleanup Order (Foreign Key Dependencies):</strong>
     * 1. Orders are deleted first (cascade deletes order_items due to @OneToMany cascade)
     * 2. Products are deleted
     * 3. Customers are deleted
     * This order respects foreign key constraints and prevents referential integrity violations.
     * 
     * <p><strong>Stock Quantities:</strong>
     * - testProductA: initial stock = 100 (for cancellation tests)
     * - testProductB: initial stock = 50 (for multi-item cancellation tests)
     * 
     * <p><strong>No @Transactional on this method:</strong>
     * Per coding-standards.md: avoid @Transactional on integration tests to prevent
     * hiding LazyInitializationException and masking real-world behavior.
     */
    @BeforeEach
    void setUp() {
        // Step 1: Delete all orders (cascade deletes order_items)
        orderRepository.deleteAll();

        // Step 2: Delete all products
        productRepository.deleteAll();

        // Step 3: Delete all customers
        customerRepository.deleteAll();

        // Create test customer
        testCustomer = Customer.builder()
                .name("Test Customer")
                .email("test@example.com")
                .phone("0123456789")
                .build();
        testCustomer = customerRepository.save(testCustomer);

        // Create test product A with 100 stock
        testProductA = Product.builder()
                .sku("SKU-A-001")
                .name("Product A")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(100)
                .build();
        testProductA = productRepository.save(testProductA);

        // Create test product B with 50 stock
        testProductB = Product.builder()
                .sku("SKU-B-001")
                .name("Product B")
                .price(BigDecimal.valueOf(20.00))
                .stockQuantity(50)
                .build();
        testProductB = productRepository.save(testProductB);
    }

    /**
     * Test: Complete order status lifecycle (PENDING → CONFIRMED → SHIPPED → DELIVERED)
     * 
     * Verifies that an order can transition through all valid states in sequence,
     * and that each status change is persisted correctly to the database.
     * 
     * <p><strong>Test Flow:</strong>
     * 1. Create order with status PENDING
     * 2. Update to CONFIRMED → query DB, verify status is CONFIRMED
     * 3. Update to SHIPPED → query DB, verify status is SHIPPED
     * 4. Update to DELIVERED → query DB, verify status is DELIVERED
     * 
     * <p><strong>Assertions:</strong>
     * - After each update, query fresh order from DB
     * - Verify status matches expected value
     * - Verify updatedAt timestamp is set
     * - Verify order ID remains consistent
     * 
     * @see Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 5.1-5.4
     */
    @Test
    @DisplayName("Should complete full status lifecycle: PENDING → CONFIRMED → SHIPPED → DELIVERED")
    void testFullStatusLifecycle() {
        // Step 1: Create order with status PENDING
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-lifecycle-1")
                .build();
        order = orderRepository.save(order);

        Long orderId = order.getId();
        var initialUpdatedAt = order.getUpdatedAt();

        // Step 2: Update to CONFIRMED
        var confirmedResponse = orderService.updateOrderStatus(orderId, "CONFIRMED");
        assertEquals("CONFIRMED", confirmedResponse.status());
        
        // Query DB to verify persistence
        var confirmedOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.CONFIRMED, confirmedOrder.getStatus());
        assertNotNull(confirmedOrder.getUpdatedAt());

        // Step 3: Update to SHIPPED
        var shippedResponse = orderService.updateOrderStatus(orderId, "SHIPPED");
        assertEquals("SHIPPED", shippedResponse.status());
        
        // Query DB to verify persistence
        var shippedOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.SHIPPED, shippedOrder.getStatus());

        // Step 4: Update to DELIVERED
        var deliveredResponse = orderService.updateOrderStatus(orderId, "DELIVERED");
        assertEquals("DELIVERED", deliveredResponse.status());
        
        // Query DB to verify persistence
        var deliveredOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.DELIVERED, deliveredOrder.getStatus());
    }

    /**
     * Test: Cancellation from PENDING state with stock restoration
     * 
     * Verifies that when an order is cancelled from PENDING state:
     * 1. Order status changes to CANCELLED
     * 2. Stock quantities are restored to original levels
     * 
     * <p><strong>Test Flow:</strong>
     * 1. Create order with 2 items (product A: qty 10, product B: qty 5)
     * 2. Record initial stock quantities
     * 3. Simulate stock deduction (as would happen in createOrder)
     * 4. Cancel the order
     * 5. Query DB to verify stock restoration
     * 
     * <p><strong>Stock Verification:</strong>
     * - Initial: productA = 100, productB = 50
     * - After deduction: productA = 90, productB = 45
     * - After cancellation: productA = 100, productB = 50 (fully restored)
     * 
     * @see Requirements 3.11, 3.12, 5.3
     */
    @Test
    @DisplayName("Should cancel order from PENDING and restore stock completely")
    void testCancelFromPendingRestoresStock() {
        // Initial stock levels
        assertEquals(100, testProductA.getStockQuantity());
        assertEquals(50, testProductB.getStockQuantity());

        // Step 1: Create order with 2 items
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(150.00))
                .idempotencyKey("test-key-cancel-pending-1")
                .build();

        OrderItem itemA = OrderItem.builder()
                .order(order)
                .product(testProductA)
                .quantity(10)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        OrderItem itemB = OrderItem.builder()
                .order(order)
                .product(testProductB)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(20.00))
                .build();

        order.setItems(List.of(itemA, itemB));
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Step 2: Simulate stock deduction (as in createOrder)
        testProductA.setStockQuantity(90);
        testProductB.setStockQuantity(45);
        testProductA = productRepository.save(testProductA);
        testProductB = productRepository.save(testProductB);

        // Verify stock was deducted
        assertEquals(90, productRepository.findById(testProductA.getId()).orElseThrow().getStockQuantity());
        assertEquals(45, productRepository.findById(testProductB.getId()).orElseThrow().getStockQuantity());

        // Step 3: Cancel the order
        var cancelResponse = orderService.updateOrderStatus(orderId, "CANCELLED");
        assertEquals("CANCELLED", cancelResponse.status());

        // Step 4: Query DB to verify stock restoration
        var productAAfterCancel = productRepository.findById(testProductA.getId()).orElseThrow();
        var productBAfterCancel = productRepository.findById(testProductB.getId()).orElseThrow();

        // Verify stock fully restored
        assertEquals(100, productAAfterCancel.getStockQuantity(), 
                "Product A stock should be restored to 100");
        assertEquals(50, productBAfterCancel.getStockQuantity(), 
                "Product B stock should be restored to 50");

        // Verify order status persisted
        var cancelledOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.CANCELLED, cancelledOrder.getStatus());
    }

    /**
     * Test: Cancellation from CONFIRMED state with stock restoration
     * 
     * Verifies that cancellation is allowed from CONFIRMED state and stock is restored.
     * This complements testCancelFromPendingRestoresStock() to test all valid cancellation paths.
     * 
     * <p><strong>Test Flow:</strong>
     * 1. Create order in CONFIRMED state
     * 2. Deduct stock (simulating createOrder)
     * 3. Cancel the order
     * 4. Query DB to verify stock restoration
     * 
     * <p><strong>Stock Verification:</strong>
     * - Initial: productA = 100
     * - After deduction: productA = 80
     * - After cancellation from CONFIRMED: productA = 100 (fully restored)
     * 
     * @see Requirements 3.11, 3.12, 5.2 (CONFIRMED → CANCELLED transition)
     */
    @Test
    @DisplayName("Should cancel order from CONFIRMED and restore stock completely")
    void testCancelFromConfirmedRestoresStock() {
        // Initial stock
        assertEquals(100, testProductA.getStockQuantity());

        // Step 1: Create order in CONFIRMED state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)  // Start in CONFIRMED
                .totalAmount(BigDecimal.valueOf(200.00))
                .idempotencyKey("test-key-cancel-confirmed-1")
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(testProductA)
                .quantity(20)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        order.setItems(List.of(item));
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Step 2: Simulate stock deduction
        testProductA.setStockQuantity(80);
        testProductA = productRepository.save(testProductA);

        assertEquals(80, productRepository.findById(testProductA.getId()).orElseThrow().getStockQuantity());

        // Step 3: Cancel the order from CONFIRMED
        var cancelResponse = orderService.updateOrderStatus(orderId, "CANCELLED");
        assertEquals("CANCELLED", cancelResponse.status());

        // Step 4: Query DB to verify stock restoration
        var productAfterCancel = productRepository.findById(testProductA.getId()).orElseThrow();
        assertEquals(100, productAfterCancel.getStockQuantity(), 
                "Product stock should be fully restored from CONFIRMED cancellation");

        var cancelledOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.CANCELLED, cancelledOrder.getStatus());
    }

    /**
     * Test: Prevent invalid transition SHIPPED → CANCELLED
     * 
     * Verifies that the state machine prevents transitioning from SHIPPED to CANCELLED.
     * This test ensures data integrity by preventing unauthorized cancellations
     * after shipment has begun.
     * 
     * <p><strong>Expected Behavior:</strong>
     * - Attempting SHIPPED → CANCELLED should throw IllegalStateException
     * - Order status should remain SHIPPED (not changed)
     * - Stock should NOT be restored (no stock modification attempted)
     * 
     * <p><strong>Assertions:</strong>
     * - Exception message contains "Không thể chuyển từ SHIPPED thành CANCELLED"
     * - Database query confirms status is still SHIPPED
     * - Stock quantities remain unchanged
     * 
     * @see Requirements 3.5, 3.7 (invalid transitions)
     */
    @Test
    @DisplayName("Should prevent invalid transition SHIPPED → CANCELLED")
    void testPreventShippedToCancelledTransition() {
        // Initial stock
        assertEquals(100, testProductA.getStockQuantity());

        // Create order in SHIPPED state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.SHIPPED)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-invalid-shipped-1")
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(testProductA)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        order.setItems(List.of(item));
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Deduct stock (simulating order creation)
        testProductA.setStockQuantity(95);
        testProductA = productRepository.save(testProductA);

        assertEquals(95, productRepository.findById(testProductA.getId()).orElseThrow().getStockQuantity());

        // Attempt invalid transition SHIPPED → CANCELLED
        var exception = assertThrows(IllegalStateException.class, 
                () -> orderService.updateOrderStatus(orderId, "CANCELLED"),
                "Should throw IllegalStateException for invalid SHIPPED → CANCELLED transition");

        assertTrue(exception.getMessage().contains("Không thể chuyển từ"),
                "Exception message should indicate invalid transition");

        // Query DB to verify status NOT changed
        var orderAfterAttempt = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.SHIPPED, orderAfterAttempt.getStatus(),
                "Status should remain SHIPPED after failed transition");

        // Verify stock was NOT restored (should still be 95)
        var productAfterAttempt = productRepository.findById(testProductA.getId()).orElseThrow();
        assertEquals(95, productAfterAttempt.getStockQuantity(),
                "Stock should NOT be restored when invalid SHIPPED → CANCELLED is rejected");
    }

    /**
     * Test: Prevent invalid transition DELIVERED → CANCELLED
     * 
     * Verifies that the state machine prevents transitioning from DELIVERED to CANCELLED.
     * DELIVERED is a terminal state and should not allow any further transitions.
     * 
     * <p><strong>Expected Behavior:</strong>
     * - Attempting DELIVERED → CANCELLED should throw IllegalStateException
     * - Order status should remain DELIVERED
     * - Stock should NOT be restored (terminal state prevents modification)
     * 
     * <p><strong>Assertions:</strong>
     * - Exception thrown with appropriate message
     * - Database confirms status is still DELIVERED
     * - Stock remains unchanged
     * 
     * @see Requirements 3.5, 3.7, 3.11 (terminal state, no cancellation allowed)
     */
    @Test
    @DisplayName("Should prevent invalid transition DELIVERED → CANCELLED")
    void testPreventDeliveredToCancelledTransition() {
        // Initial stock
        assertEquals(100, testProductA.getStockQuantity());

        // Create order in DELIVERED state (terminal)
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.DELIVERED)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-invalid-delivered-1")
                .build();

        OrderItem item = OrderItem.builder()
                .order(order)
                .product(testProductA)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        order.setItems(List.of(item));
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Deduct stock (simulating order creation)
        testProductA.setStockQuantity(95);
        testProductA = productRepository.save(testProductA);

        assertEquals(95, productRepository.findById(testProductA.getId()).orElseThrow().getStockQuantity());

        // Attempt invalid transition DELIVERED → CANCELLED
        var exception = assertThrows(IllegalStateException.class, 
                () -> orderService.updateOrderStatus(orderId, "CANCELLED"),
                "Should throw IllegalStateException for invalid DELIVERED → CANCELLED transition");

        assertTrue(exception.getMessage().contains("Không thể chuyển từ"),
                "Exception message should indicate invalid transition");

        // Query DB to verify status NOT changed
        var orderAfterAttempt = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.DELIVERED, orderAfterAttempt.getStatus(),
                "Status should remain DELIVERED after failed transition");

        // Verify stock was NOT restored (terminal state prevents modification)
        var productAfterAttempt = productRepository.findById(testProductA.getId()).orElseThrow();
        assertEquals(95, productAfterAttempt.getStockQuantity(),
                "Stock should NOT be restored from terminal DELIVERED state");
    }

    /**
     * Test: Prevent invalid transition PENDING → SHIPPED (skips CONFIRMED)
     * 
     * Verifies that the state machine enforces strict ordering.
     * PENDING must transition to CONFIRMED before SHIPPED.
     * 
     * <p><strong>Expected Behavior:</strong>
     * - Attempting PENDING → SHIPPED should throw IllegalStateException
     * - Order status should remain PENDING
     * - Database confirms no state change
     * 
     * @see Requirements 3.3 (state machine validation)
     */
    @Test
    @DisplayName("Should prevent skipping CONFIRMED: PENDING → SHIPPED")
    void testPreventPendingToShippedSkip() {
        // Create order in PENDING state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-invalid-pending-shipped-1")
                .build();
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Attempt invalid transition PENDING → SHIPPED (should skip CONFIRMED)
        var exception = assertThrows(IllegalStateException.class, 
                () -> orderService.updateOrderStatus(orderId, "SHIPPED"),
                "Should throw IllegalStateException for PENDING → SHIPPED (skips CONFIRMED)");

        assertTrue(exception.getMessage().contains("Không thể chuyển từ"),
                "Exception message should indicate invalid transition");

        // Query DB to verify status NOT changed
        var orderAfterAttempt = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.PENDING, orderAfterAttempt.getStatus(),
                "Status should remain PENDING after invalid SHIPPED attempt");
    }

    /**
     * Test: Prevent self-transition (same status to same status)
     * 
     * Verifies that the state machine rejects transitions where new status equals current status.
     * This prevents unnecessary database updates and ensures intentional status changes.
     * 
     * <p><strong>Expected Behavior:</strong>
     * - Attempting CONFIRMED → CONFIRMED should throw IllegalStateException
     * - Order status should remain CONFIRMED
     * - Database confirms no change
     * 
     * @see Requirements 3.14 (reject self-transitions)
     */
    @Test
    @DisplayName("Should prevent self-transition CONFIRMED → CONFIRMED")
    void testPreventSelfTransition() {
        // Create order in CONFIRMED state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-self-transition-1")
                .build();
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Attempt self-transition
        var exception = assertThrows(IllegalStateException.class, 
                () -> orderService.updateOrderStatus(orderId, "CONFIRMED"),
                "Should throw IllegalStateException for self-transition");

        assertTrue(exception.getMessage().contains("Trạng thái mới phải khác"),
                "Exception message should indicate self-transition rejection");

        // Query DB to verify status unchanged
        var orderAfterAttempt = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.CONFIRMED, orderAfterAttempt.getStatus(),
                "Status should remain CONFIRMED after self-transition attempt");
    }

    /**
     * Test: Prevent transition with invalid status string
     * 
     * Verifies that invalid status values (e.g., "INVALID_STATUS") are rejected
     * before state machine validation occurs.
     * 
     * <p><strong>Expected Behavior:</strong>
     * - Attempting to transition to invalid status should throw IllegalArgumentException
     * - Order status should remain unchanged
     * 
     * @see Requirements 3.1, 3.13 (status validation)
     */
    @Test
    @DisplayName("Should reject invalid status value")
    void testRejectInvalidStatusValue() {
        // Create order in PENDING state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-invalid-status-1")
                .build();
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Attempt transition to invalid status
        var exception = assertThrows(IllegalArgumentException.class, 
                () -> orderService.updateOrderStatus(orderId, "INVALID_STATUS"),
                "Should throw IllegalArgumentException for invalid status value");

        assertTrue(exception.getMessage().contains("Trạng thái không hợp lệ"),
                "Exception message should indicate invalid status value");

        // Query DB to verify status unchanged
        var orderAfterAttempt = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.PENDING, orderAfterAttempt.getStatus(),
                "Status should remain PENDING after invalid status attempt");
    }

    /**
     * Test: Prevent transition for non-existent order
     * 
     * Verifies that attempting to update status of a non-existent order
     * throws EntityNotFoundException.
     * 
     * <p><strong>Expected Behavior:</strong>
     * - Attempting to update non-existent order should throw EntityNotFoundException
     * - Exception message contains order ID in error text
     * 
     * @see Requirements 3.1 (order not found)
     */
    @Test
    @DisplayName("Should throw EntityNotFoundException for non-existent order")
    void testUpdateNonExistentOrderThrowsNotFound() {
        Long nonExistentOrderId = 99999L;

        // Attempt to update non-existent order
        var exception = assertThrows(Exception.class, 
                () -> orderService.updateOrderStatus(nonExistentOrderId, "CONFIRMED"),
                "Should throw exception for non-existent order");

        assertTrue(exception.getMessage().contains("Không tìm thấy đơn hàng"),
                "Exception message should indicate order not found");
    }

    /**
     * Test: Valid transition CONFIRMED → SHIPPED
     * 
     * Verifies a valid state transition in the middle of the lifecycle.
     * This complements testFullStatusLifecycle() by testing individual transitions.
     * 
     * <p><strong>Test Flow:</strong>
     * 1. Create order in CONFIRMED state
     * 2. Update to SHIPPED
     * 3. Query DB to verify status persistence
     * 
     * @see Requirements 3.3 (CONFIRMED → SHIPPED transition)
     */
    @Test
    @DisplayName("Should allow valid transition CONFIRMED → SHIPPED")
    void testValidConfirmedToShippedTransition() {
        // Create order in CONFIRMED state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-valid-confirmed-shipped-1")
                .build();
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Update to SHIPPED
        var response = orderService.updateOrderStatus(orderId, "SHIPPED");
        assertEquals("SHIPPED", response.status());

        // Query DB to verify persistence
        var updatedOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.SHIPPED, updatedOrder.getStatus());
    }

    /**
     * Test: Valid transition PENDING → CONFIRMED
     * 
     * Verifies the initial valid transition from PENDING to CONFIRMED.
     * This is the most common first transition in the order lifecycle.
     * 
     * <p><strong>Test Flow:</strong>
     * 1. Create order in PENDING state
     * 2. Update to CONFIRMED
     * 3. Query DB to verify status persistence
     * 
     * @see Requirements 3.2 (PENDING → CONFIRMED transition)
     */
    @Test
    @DisplayName("Should allow valid transition PENDING → CONFIRMED")
    void testValidPendingToConfirmedTransition() {
        // Create order in PENDING state
        Order order = Order.builder()
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(100.00))
                .idempotencyKey("test-key-valid-pending-confirmed-1")
                .build();
        order = orderRepository.save(order);

        Long orderId = order.getId();

        // Update to CONFIRMED
        var response = orderService.updateOrderStatus(orderId, "CONFIRMED");
        assertEquals("CONFIRMED", response.status());

        // Query DB to verify persistence
        var updatedOrder = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.CONFIRMED, updatedOrder.getStatus());
    }
}

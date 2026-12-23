package com.rikkei.oms.integration;

import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.entity.Customer;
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
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Concurrency and idempotency integration tests for order creation.
 * 
 * This test class verifies the order management system's correctness under concurrent access,
 * ensuring that pessimistic locks prevent stock overselling and that idempotency keys
 * prevent duplicate orders and multiple stock deductions.
 * 
 * <p><strong>Test Constraints Followed:</strong>
 * - NO @Transactional annotation (prevents hiding LazyInitializationException)
 * - Clean up test data in @BeforeEach in foreign-key dependency order
 * - Singleton PostgreSQLContainer with @ServiceConnection inherited from AbstractIntegrationTest
 * - Each test uses ExecutorService with two CountDownLatches (startGate, doneGate) to enforce
 *   synchronous concurrent thread execution and proper assertion timing
 * 
 * <p><strong>Task Coverage:</strong>
 * - Task 8.3: Concurrent Stock Deduction with Pessimistic Lock
 * - Task 8.5: Concurrent Idempotency with Multiple Threads
 * 
 * @see AbstractIntegrationTest for PostgreSQL container setup
 * @see OrderService for order creation implementation
 * @see Requirements 1.4, 1.9, 3.1, 3.3, 3.5, 3.6, 8.3, 8.5
 */
@DisplayName("Order Concurrency Integration Tests")
public class OrderConcurrencyIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CustomerRepository customerRepository;

    /**
     * Cleans up test data in @BeforeEach to ensure test isolation.
     * 
     * Foreign-key dependency order for cleanup:
     * 1. Delete orders (deletes cascade-related order_items via cascade delete)
     * 2. Delete products
     * 3. Delete customers
     * 
     * This prevents foreign-key constraint violations during cleanup.
     */
    @BeforeEach
    void setUp() {
        orderRepository.deleteAll();
        productRepository.deleteAll();
        customerRepository.deleteAll();
    }

    /**
     * Task 8.3: Concurrent Stock Deduction with Pessimistic Locking
     * 
     * Verifies that concurrent order creation on limited stock:
     * 1. Deducts stock atomically (never goes negative or oversells)
     * 2. Exactly 5 out of 10 concurrent threads succeed
     * 3. Exactly 5 out of 10 concurrent threads fail with IllegalStateException
     * 4. Final stock quantity is exactly 0 (no race conditions)
     * 5. Exactly 5 orders are created in the database
     * 6. No deadlocks occur (pessimistic locks in ascending productId order)
     * 
     * <p><strong>Scenario:</strong>
     * - Create 1 product with stockQuantity = 5
     * - Start 10 threads that attempt to concurrently create orders (each thread quantity = 1)
     * - Use startGate to synchronize all threads to start at the same time
     * - Use doneGate to wait for all threads to complete before asserting
     * 
     * <p><strong>Expected Behavior:</strong>
     * - 5 threads succeed: orders created, stock deducted, 1 order per success
     * - 5 threads fail: IllegalStateException (insufficient stock), no orders created
     * - Final state: stockQuantity = 0, orderRepository.count() = 5
     * - No negative stock (stock never goes below 0)
     * - No deadlocks (all threads complete successfully)
     * 
     * @throws InterruptedException if thread execution is interrupted
     * @see Requirements 1.4, 1.9, 3.1, 3.3, 3.5, 3.6, 8.3
     */
    @Test
    @DisplayName("Should handle 10 concurrent orders on 5-unit stock with pessimistic lock")
    void testConcurrentStockDeductionWithPessimisticLock() throws InterruptedException {
        // Arrange: Create test data
        Customer customer = customerRepository.save(
                Customer.builder()
                        .name("Test Customer")
                        .email("customer@example.com")
                        .phone("0123456789")
                        .build()
        );

        Product product = productRepository.save(
                Product.builder()
                        .sku("TEST-SKU-001")
                        .name("Test Product")
                        .price(BigDecimal.valueOf(100))
                        .stockQuantity(5)
                        .build()
        );

        // Concurrency setup: ExecutorService with 10 threads
        ExecutorService executor = Executors.newFixedThreadPool(10);

        // Latches for thread synchronization
        // startGate: all threads wait here until released (enforces simultaneous start)
        // doneGate: main thread waits here until all worker threads complete (enforces completion before assert)
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(10);

        // Track results: success count, failure count, and order IDs
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);
        Set<Long> createdOrderIds = new HashSet<>();

        // Act: Submit 10 threads to create orders concurrently
        for (int i = 0; i < 10; i++) {
            executor.submit(() -> {
                try {
                    // Wait for all threads to reach this point (enforces synchronous start)
                    startGate.await();

                    // Create order request with quantity = 1 and unique idempotency key
                    CreateOrderRequest request = new CreateOrderRequest(
                            customer.getId(),
                            List.of(
                                    new CreateOrderItemRequest(product.getId(), 1)
                            )
                    );

                    String idempotencyKey = "concurrent-test-" + UUID.randomUUID();

                    // Attempt to create order
                    var response = orderService.createOrder(request, idempotencyKey);

                    // Track success
                    successCount.incrementAndGet();
                    createdOrderIds.add(response.id());

                } catch (IllegalStateException ex) {
                    // Expected: insufficient stock after 5 successful orders
                    if (ex.getMessage() != null && ex.getMessage().contains("Không đủ tồn kho")) {
                        failureCount.incrementAndGet();
                    } else {
                        // Unexpected IllegalStateException - rethrow for test failure
                        throw ex;
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(ex);
                } finally {
                    // Signal that this thread has completed
                    doneGate.countDown();
                }
            });
        }

        // Release all threads to start simultaneously
        startGate.countDown();

        // Wait for all threads to complete (or timeout)
        boolean completed = doneGate.await(10, java.util.concurrent.TimeUnit.SECONDS);
        executor.shutdown();

        // Assert: Verify results
        assertTrue(completed, "Threads did not complete within timeout - possible deadlock");
        assertEquals(5, successCount.get(), "Expected 5 successful order creations");
        assertEquals(5, failureCount.get(), "Expected 5 failed order creations (insufficient stock)");
        assertEquals(5, createdOrderIds.size(), "Expected 5 unique order IDs created");

        // Verify database state
        assertEquals(5, orderRepository.count(), "Expected 5 orders in database");

        // Verify stock was deducted exactly to 0 (no overselling, no negative stock)
        Product finalProduct = productRepository.findById(product.getId()).orElseThrow();
        assertEquals(0, finalProduct.getStockQuantity(), 
                "Expected stock quantity to be 0 after 5 deductions of 1 each");

        // Verify no orders have invalid status
        orderRepository.findAll().forEach(order ->
                assertEquals(OrderStatus.PENDING, order.getStatus(),
                        "Expected all created orders to have PENDING status")
        );
    }

    /**
     * Task 8.5: Concurrent Idempotency with Multiple Threads
     * 
     * Verifies that concurrent requests with the SAME Idempotency-Key:
     * 1. Result in exactly 1 order created (database UNIQUE constraint enforced)
     * 2. All 5 concurrent threads receive the same OrderResponse
     * 3. Stock is deducted exactly once (no multiple deductions from duplicate requests)
     * 4. Final stock quantity reflects exactly 1 deduction
     * 5. No DataIntegrityViolationException leaks to client (caught by OrderService)
     * 
     * <p><strong>Scenario:</strong>
     * - Create 1 product with stockQuantity = 10
     * - Start 5 threads that all send requests with:
     *   - SAME Idempotency-Key
     *   - Same customerId and product ID (quantity = 2)
     * - Use startGate to synchronize all threads to start at the same time
     * - Use doneGate to wait for all threads to complete before asserting
     * 
     * <p><strong>Expected Behavior:</strong>
     * - All 5 threads succeed: they receive valid OrderResponse
     * - All 5 responses have the same OrderId
     * - Only 1 order created in database: orderRepository.count() = 1
     * - Stock deducted exactly once: stockQuantity = 10 - 2 = 8
     * - No exceptions thrown to test code
     * - No DataIntegrityViolationException leaks (caught by OrderService)
     * 
     * @throws InterruptedException if thread execution is interrupted
     * @see Requirements 2.1-2.6, 3.1-3.6, 8.5
     */
    @Test
    @DisplayName("Should handle 5 concurrent requests with same Idempotency-Key (create 1 order)")
    void testConcurrentIdempotencyWithSameKey() throws InterruptedException {
        // Arrange: Create test data
        Customer customer = customerRepository.save(
                Customer.builder()
                        .name("Test Customer")
                        .email("customer@example.com")
                        .phone("0123456789")
                        .build()
        );

        Product product = productRepository.save(
                Product.builder()
                        .sku("TEST-SKU-002")
                        .name("Test Product for Idempotency")
                        .price(BigDecimal.valueOf(100))
                        .stockQuantity(10)
                        .build()
        );

        // Shared idempotency key for all concurrent requests
        String sharedIdempotencyKey = "idempotency-test-" + UUID.randomUUID();

        // Concurrency setup: ExecutorService with 5 threads
        ExecutorService executor = Executors.newFixedThreadPool(5);

        // Latches for thread synchronization
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(5);

        // Track results: order IDs, exception counts
        List<Long> receivedOrderIds = new ArrayList<>();
        AtomicInteger exceptionCount = new AtomicInteger(0);

        // Act: Submit 5 threads to create orders with same idempotency key concurrently
        for (int i = 0; i < 5; i++) {
            executor.submit(() -> {
                try {
                    // Wait for all threads to reach this point (enforces synchronous start)
                    startGate.await();

                    // Create order request with quantity = 2 and SHARED idempotency key
                    CreateOrderRequest request = new CreateOrderRequest(
                            customer.getId(),
                            List.of(
                                    new CreateOrderItemRequest(product.getId(), 2)
                            )
                    );

                    // All threads use the SAME idempotency key (this is the key test)
                    var response = orderService.createOrder(request, sharedIdempotencyKey);

                    // Track order ID received by this thread
                    synchronized (receivedOrderIds) {
                        receivedOrderIds.add(response.id());
                    }

                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(ex);
                } catch (Exception ex) {
                    // Track any unexpected exceptions
                    exceptionCount.incrementAndGet();
                    throw new RuntimeException("Unexpected exception during concurrent idempotent request", ex);
                } finally {
                    // Signal that this thread has completed
                    doneGate.countDown();
                }
            });
        }

        // Release all threads to start simultaneously
        startGate.countDown();

        // Wait for all threads to complete (or timeout)
        boolean completed = doneGate.await(10, java.util.concurrent.TimeUnit.SECONDS);
        executor.shutdown();

        // Assert: Verify results
        assertTrue(completed, "Threads did not complete within timeout");
        assertEquals(0, exceptionCount.get(), "Expected no exceptions thrown to client");
        assertEquals(5, receivedOrderIds.size(), "Expected all 5 threads to receive order responses");

        // Verify all threads received the SAME order ID
        Long firstOrderId = receivedOrderIds.get(0);
        for (int i = 1; i < receivedOrderIds.size(); i++) {
            assertEquals(firstOrderId, receivedOrderIds.get(i),
                    "Expected all concurrent requests to receive the same OrderId");
        }

        // Verify database state
        assertEquals(1, orderRepository.count(), 
                "Expected exactly 1 order created (not 5 duplicates)");

        // Verify the created order matches the first response
        var createdOrder = orderRepository.findById(firstOrderId).orElseThrow();
        assertEquals(sharedIdempotencyKey, createdOrder.getIdempotencyKey(),
                "Expected order to have the shared idempotency key");
        assertEquals(OrderStatus.PENDING, createdOrder.getStatus(),
                "Expected order status to be PENDING");

        // Verify stock was deducted exactly once (quantity = 2)
        Product finalProduct = productRepository.findById(product.getId()).orElseThrow();
        assertEquals(8, finalProduct.getStockQuantity(),
                "Expected stock quantity to be 8 (10 - 2 from single deduction)");

        // Verify no negative stock
        assertTrue(finalProduct.getStockQuantity() >= 0,
                "Stock quantity should never be negative");

        // Verify order items count and total amount via Service (keeps Hibernate session open)
        var orderDetails = orderService.getOrderDetails(firstOrderId);
        assertEquals(1, orderDetails.items().size(),
                "Expected 1 order item");
        assertEquals(2, orderDetails.items().get(0).quantity(),
                "Expected order item quantity to be 2");
        assertEquals(0, new BigDecimal("200").compareTo(orderDetails.totalAmount()),
                "Expected total amount to be 200 (100 * 2)");
    }
}

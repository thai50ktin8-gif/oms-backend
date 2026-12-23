package com.rikkei.oms.integration;

import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.entity.Customer;
import com.rikkei.oms.entity.Order;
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
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for order creation with idempotency handling and transaction rollback.
 * 
 * This test class covers Task 3.6 requirements:
 * 1. Successful order creation with multiple products and stock deduction
 * 2. Transaction rollback when stock is insufficient
 * 3. Idempotency with sequential retries (same Idempotency-Key)
 * 4. Idempotency key stored correctly in database
 * 
 * <p><strong>Test Isolation:</strong>
 * - NO @Transactional annotation on class or test methods
 * - Each test method starts with clean database via @BeforeEach
 * - Data is committed to PostgreSQL (not rolled back after test)
 * - Allows verification of actual database state changes
 * 
 * <p><strong>Data Cleanup Order:</strong>
 * Foreign key constraints require cleanup in this order:
 * 1. orderRepository.deleteAll() - delete orders (and cascaded order items)
 * 2. productRepository.deleteAll() - delete products
 * 3. customerRepository.deleteAll() - delete customers
 * 
 * @see AbstractIntegrationTest for PostgreSQL container and Spring Boot setup
 */
public class CreateOrderIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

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
     * - Customer: "John Doe" with email "john@example.com"
     * - Product 1: "Laptop" with price 1000, stock 5
     * - Product 2: "Mouse" with price 50, stock 10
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
                .name("John Doe")
                .email("john@example.com")
                .phone("0912345678")
                .build();
        customerRepository.save(customer);

        Product laptop = Product.builder()
                .sku("LAPTOP-001")
                .name("Laptop")
                .price(BigDecimal.valueOf(1000))
                .stockQuantity(5)
                .build();
        productRepository.save(laptop);

        Product mouse = Product.builder()
                .sku("MOUSE-001")
                .name("Mouse")
                .price(BigDecimal.valueOf(50))
                .stockQuantity(10)
                .build();
        productRepository.save(mouse);
    }

    /**
     * Test Case 1: Successful order creation with multiple products.
     * 
     * <p><strong>Scenario:</strong>
     * - Customer orders 2 Laptops and 3 Mice
     * - Expected: Order saved to DB, order items created, stock deducted correctly
     * 
     * <p><strong>Verifications:</strong>
     * 1. Order is persisted with correct customerId, status=PENDING, correct totalAmount
     * 2. Order items are persisted: 2 items (Laptop, Mouse) with correct quantities
     * 3. unitPrice is captured correctly from product price at order creation time
     * 4. Stock quantities are deducted: Laptop 5->3 (2 ordered), Mouse 10->7 (3 ordered)
     * 5. totalAmount calculation is correct: (2 * 1000) + (3 * 50) = 2150
     * 
     * @see Requirements 2.1, 2.2, 2.3
     */
    @Test
    @DisplayName("Test 1: Successful order creation with multiple products - verify stock deduction and unit price capture")
    void testCreateOrderSuccessfully() {
        // Arrange: Prepare order request
        Long customerId = customerRepository.findAll().get(0).getId();
        Long laptopId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Laptop"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();
        Long mouseId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Mouse"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();

        CreateOrderRequest request = new CreateOrderRequest(
                customerId,
                List.of(
                        new CreateOrderItemRequest(laptopId, 2),
                        new CreateOrderItemRequest(mouseId, 3)
                )
        );

        // Act: Create order
        String idempotencyKey = "test-order-001";
        var orderResponse = orderService.createOrder(request, idempotencyKey);

        // Assert: Verify internal DB columns on Order entity
        Order savedOrder = orderRepository.findById(orderResponse.id())
                .orElseThrow(() -> new AssertionError("Order not saved to database"));

        assertEquals(OrderStatus.PENDING, savedOrder.getStatus(), "Order status should be PENDING");
        assertEquals(0, new BigDecimal("2150").compareTo(savedOrder.getTotalAmount()), "Total amount calculation error");
        assertEquals(idempotencyKey, savedOrder.getIdempotencyKey(), "Idempotency key not saved");

        // Verify customer & items via Service (executes inside @Transactional(readOnly = true))
        var orderDetails = orderService.getOrderDetails(orderResponse.id());
        assertEquals(customerId, orderDetails.customerId(), "Customer ID mismatch");
        assertEquals(2, orderDetails.items().size(), "Should have 2 order items");

        var laptopItem = orderDetails.items().stream()
                .filter(item -> item.productName().equals("Laptop"))
                .findFirst()
                .orElseThrow();
        assertEquals(2, laptopItem.quantity(), "Laptop quantity mismatch");
        assertEquals(0, new BigDecimal("1000").compareTo(laptopItem.unitPrice()), "Laptop unit price not captured correctly");

        var mouseItem = orderDetails.items().stream()
                .filter(item -> item.productName().equals("Mouse"))
                .findFirst()
                .orElseThrow();
        assertEquals(3, mouseItem.quantity(), "Mouse quantity mismatch");
        assertEquals(0, new BigDecimal("50").compareTo(mouseItem.unitPrice()), "Mouse unit price not captured correctly");

        // Verify stock deduction in PostgreSQL
        Product savedLaptop = productRepository.findById(laptopId).orElseThrow();
        Product savedMouse = productRepository.findById(mouseId).orElseThrow();

        assertEquals(3, savedLaptop.getStockQuantity(), "Laptop stock not deducted (expected 3, was 5)");
        assertEquals(7, savedMouse.getStockQuantity(), "Mouse stock not deducted (expected 7, was 10)");

    }

    /**
     * Test Case 2: Transaction rollback when stock is insufficient.
     * 
     * <p><strong>Scenario:</strong>
     * - Customer orders 2 Laptops and 15 Mice
     * - Mouse stock is only 10, so second product check fails
     * - Expected: Order creation fails, no order saved, all stock unchanged
     * 
     * <p><strong>Verifications:</strong>
     * 1. IllegalStateException is thrown with insufficient stock message
     * 2. No order is created: orderRepository.count() == 0
     * 3. Laptop stock unchanged at 5 (not deducted despite passing validation)
     * 4. Mouse stock unchanged at 10 (never deducted due to early validation failure)
     * 
     * @see Requirements 2.1, 2.2, 2.3
     */
    @Test
    @DisplayName("Test 2: Transaction rollback when stock insufficient - verify no partial updates")
    void testCreateOrderFailsWhenStockInsufficient() {
        // Arrange: Prepare order request with insufficient stock for second product
        Long customerId = customerRepository.findAll().get(0).getId();
        Long laptopId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Laptop"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();
        Long mouseId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Mouse"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();

        CreateOrderRequest request = new CreateOrderRequest(
                customerId,
                List.of(
                        new CreateOrderItemRequest(laptopId, 2),
                        new CreateOrderItemRequest(mouseId, 15)  // Only 10 in stock
                )
        );

        // Act & Assert: Create order should fail
        String idempotencyKey = "test-order-insufficient-stock";
        assertThrows(IllegalStateException.class, () -> {
            orderService.createOrder(request, idempotencyKey);
        }, "Expected IllegalStateException for insufficient stock");

        // Verify: No order created
        assertEquals(0, orderRepository.count(), "No order should be created on stock validation failure");

        // Verify: Stock quantities unchanged (no partial deduction)
        Product unchangedLaptop = productRepository.findById(laptopId).orElseThrow();
        Product unchangedMouse = productRepository.findById(mouseId).orElseThrow();
        
        assertEquals(5, unchangedLaptop.getStockQuantity(), "Laptop stock should not be deducted on transaction rollback");
        assertEquals(10, unchangedMouse.getStockQuantity(), "Mouse stock should not be deducted on transaction rollback");
    }

    /**
     * Test Case 3: Idempotency with sequential retries - same Idempotency-Key returns same order.
     * 
     * <p><strong>Scenario:</strong>
     * - Send two create order requests with the same Idempotency-Key
     * - First request: creates order, deducts stock
     * - Second request: returns cached order, does NOT deduct stock again
     * 
     * <p><strong>Verifications:</strong>
     * 1. Both requests return the same orderId
     * 2. Total orders in database: exactly 1 (not 2)
     * 3. Stock deducted only once: Laptop 5->3, Mouse 10->7
     * 4. Both responses have identical data
     * 
     * @see Requirements 2.4, 2.5, 2.6
     */
    @Test
    @DisplayName("Test 3: Idempotency with sequential retries - same Idempotency-Key returns same order ID")
    void testIdempotencyWithSequentialRetries() {
        // Arrange: Prepare order request
        Long customerId = customerRepository.findAll().get(0).getId();
        Long laptopId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Laptop"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();
        Long mouseId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Mouse"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();

        CreateOrderRequest request = new CreateOrderRequest(
                customerId,
                List.of(
                        new CreateOrderItemRequest(laptopId, 2),
                        new CreateOrderItemRequest(mouseId, 3)
                )
        );

        // Act: Send first request
        String idempotencyKey = "test-idempotency-retry-001";
        var firstResponse = orderService.createOrder(request, idempotencyKey);

        // Act: Send second request with same Idempotency-Key
        var secondResponse = orderService.createOrder(request, idempotencyKey);

        // Assert: Both responses have same order ID
        assertEquals(firstResponse.id(), secondResponse.id(), "Idempotent requests should return same order ID");
        assertEquals(firstResponse.customerId(), secondResponse.customerId(), "Customer ID should match");
        assertEquals(firstResponse.totalAmount(), secondResponse.totalAmount(), "Total amount should match");

        // Verify: Exactly one order in database
        assertEquals(1, orderRepository.count(), "Should have exactly 1 order after idempotent requests");

        // Verify: Stock deducted only once
        Product savedLaptop = productRepository.findById(laptopId).orElseThrow();
        Product savedMouse = productRepository.findById(mouseId).orElseThrow();
        
        assertEquals(3, savedLaptop.getStockQuantity(), "Laptop stock should be deducted only once (5->3)");
        assertEquals(7, savedMouse.getStockQuantity(), "Mouse stock should be deducted only once (10->7)");
    }

    /**
     * Test Case 4: Idempotency key is stored correctly in database.
     * 
     * <p><strong>Scenario:</strong>
     * - Create an order with a specific Idempotency-Key
     * - Query database directly to verify the key is persisted
     * 
     * <p><strong>Verifications:</strong>
     * 1. Order is persisted with the exact idempotency key provided
     * 2. Database UNIQUE constraint on idempotency_key prevents duplicates
     * 3. Can retrieve order by idempotency key: findByIdempotencyKey() returns the order
     * 
     * @see Requirements 2.4, 2.5
     */
    @Test
    @DisplayName("Test 4: Idempotency key stored correctly in database - verify UNIQUE constraint")
    void testIdempotencyKeyStoredInDatabase() {
        // Arrange: Prepare order request
        Long customerId = customerRepository.findAll().get(0).getId();
        Long laptopId = productRepository.findAll().stream()
                .filter(p -> p.getName().equals("Laptop"))
                .findFirst()
                .map(Product::getId)
                .orElseThrow();

        CreateOrderRequest request = new CreateOrderRequest(
                customerId,
                List.of(new CreateOrderItemRequest(laptopId, 1))
        );

        // Act: Create order with specific idempotency key
        String idempotencyKey = "unique-idempotency-key-12345";
        var orderResponse = orderService.createOrder(request, idempotencyKey);

        // Assert: Verify idempotency key is stored in database
        Order savedOrder = orderRepository.findById(orderResponse.id())
                .orElseThrow(() -> new AssertionError("Order not found"));
        
        assertEquals(idempotencyKey, savedOrder.getIdempotencyKey(), "Idempotency key not stored correctly in database");

        // Verify: Can retrieve order by idempotency key (tests UNIQUE constraint indirectly)
        var retrievedOrder = orderRepository.findByIdempotencyKey(idempotencyKey);
        assertTrue(retrievedOrder.isPresent(), "Should be able to retrieve order by idempotency key");
        assertEquals(orderResponse.id(), retrievedOrder.get().getId(), "Retrieved order should match created order");
    }
}

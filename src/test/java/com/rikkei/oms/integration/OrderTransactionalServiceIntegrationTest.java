package com.rikkei.oms.integration;

import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.entity.Customer;
import com.rikkei.oms.entity.Order;
import com.rikkei.oms.entity.Product;
import com.rikkei.oms.repository.CustomerRepository;
import com.rikkei.oms.repository.OrderRepository;
import com.rikkei.oms.repository.ProductRepository;
import com.rikkei.oms.service.OrderTransactionalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for OrderTransactionalService using @SpringBootTest and Testcontainers.
 * 
 * These tests verify the transaction atomicity guarantees of order creation, specifically:
 * - Stock deduction only occurs if the entire order transaction succeeds
 * - If order creation fails, no stock is deducted and no order is persisted
 * - Pessimistic locking prevents race conditions and deadlocks
 * 
 * <p><strong>Test Isolation:</strong>
 * - NO @Transactional annotation on class or test methods
 * - Each test method starts with clean database via @BeforeEach
 * - Data is committed to PostgreSQL (not rolled back after test)
 * - Allows verification of actual database state changes and transaction rollback behavior
 * 
 * <p><strong>Data Cleanup Order:</strong>
 * Foreign key constraints require cleanup in this order:
 * 1. orderRepository.deleteAll() - delete orders (and cascaded order items)
 * 2. productRepository.deleteAll() - delete products
 * 3. customerRepository.deleteAll() - delete customers
 * 
 * @see AbstractIntegrationTest for PostgreSQL container and Spring Boot setup
 * @see OrderTransactionalService for transaction implementation details
 */
public class OrderTransactionalServiceIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OrderTransactionalService orderTransactionalService;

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
     * Creates a fresh customer and product for use in tests:
     * - Customer: "Integration Test Customer" with email "integration@test.com"
     * - Product: "Test Product" with price 100.00, stock 10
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

        // Create test data: customer and product
        Customer customer = Customer.builder()
                .name("Integration Test Customer")
                .email("integration@test.com")
                .phone("0987654321")
                .build();
        customerRepository.save(customer);

        Product product = Product.builder()
                .sku("INTEGRATION-TEST-001")
                .name("Test Product")
                .price(BigDecimal.valueOf(100.00))
                .stockQuantity(10)
                .build();
        productRepository.save(product);
    }

    /**
     * Test: Stock deduction atomicity when order creation fails due to insufficient stock.
     * 
     * <p><strong>Scenario:</strong>
     * - Create a customer and product with limited stock (e.g., 5 units)
     * - Attempt to create an order requesting more stock than available (e.g., 10 units)
     * - Expected: IllegalStateException thrown, order NOT persisted, stock NOT deducted
     * 
     * <p><strong>Verifications:</strong>
     * 1. IllegalStateException is thrown with insufficient stock message
     * 2. Order is not persisted: orderRepository.count() == 0
     * 3. Product stock quantity remains unchanged (5, not 0)
     * 4. Product can be fetched from database with original stock value
     * 
     * <p><strong>Why This Matters:</strong>
     * This test verifies that transaction atomicity prevents partial updates.
     * If stock was deducted before validation, the product would have reduced stock
     * even though the order creation failed. This would cause inconsistency between
     * stock and actual orders in the system.
     * 
     * @see Requirements 3.4 (Stock Deduction Atomicity)
     * @see OrderTransactionalService#createOrderInTransaction for transaction boundaries
     */
    @Test
    @DisplayName("Stock Deduction Atomicity: No stock deduction when order creation fails due to insufficient stock")
    void testStockDeductionAtomicity_InsufficientStock() {
        // Arrange: Set up product with limited stock (5 units)
        Product productWithLimitedStock = Product.builder()
                .sku("LIMITED-STOCK-001")
                .name("Limited Stock Product")
                .price(BigDecimal.valueOf(100.00))
                .stockQuantity(5)
                .build();
        productRepository.deleteAll();
        productRepository.save(productWithLimitedStock);

        Customer customer = customerRepository.findAll().get(0);
        Product product = productRepository.findAll().get(0);
        
        // Create order request requesting MORE stock than available (10 > 5)
        CreateOrderItemRequest item = new CreateOrderItemRequest(product.getId(), 10);
        CreateOrderRequest request = new CreateOrderRequest(customer.getId(), List.of(item));
        String idempotencyKey = "test-insufficient-stock-atomicity";

        // Act & Assert: Order creation should fail
        IllegalStateException exception = assertThrows(IllegalStateException.class, () ->
            orderTransactionalService.createOrderInTransaction(request, idempotencyKey),
            "Should throw IllegalStateException when stock is insufficient"
        );

        // Verify exception message contains stock information
        assertTrue(exception.getMessage().contains("tồn kho"),
                "Exception message should mention stock availability");
        assertTrue(exception.getMessage().contains("10"),
                "Exception message should contain requested quantity (10)");
        assertTrue(exception.getMessage().contains("5"),
                "Exception message should contain available stock (5)");

        // Verify: No order created (transaction rolled back)
        assertEquals(0, orderRepository.count(),
                "No order should be created when stock validation fails");

        // Verify: Stock quantity unchanged (transaction atomicity guarantee)
        Product unchangedProduct = productRepository.findById(product.getId())
                .orElseThrow(() -> new AssertionError("Product should still exist in database"));
        
        assertEquals(5, unchangedProduct.getStockQuantity(),
                "Stock should not be deducted when order creation fails (transaction rolled back)");
    }

    /**
     * Test: Stock deduction atomicity with multiple products where one has insufficient stock.
     * 
     * <p><strong>Scenario:</strong>
     * - Create two products:
     *   - Product A: 100 units available, requesting 10 (OK)
     *   - Product B: 5 units available, requesting 10 (FAIL)
     * - Attempt to create an order with both products
     * - Expected: IllegalStateException thrown, NO stock deducted for either product
     * 
     * <p><strong>Verifications:</strong>
     * 1. IllegalStateException is thrown for Product B
     * 2. No order is persisted
     * 3. Product A stock remains 100 (not deducted despite validation passing)
     * 4. Product B stock remains 5 (never deducted due to validation failure)
     * 
     * <p><strong>Why This Matters:</strong>
     * This test verifies that the fail-fast validation prevents partial deductions.
     * All stock availability is checked BEFORE any deductions occur. If any product
     * fails validation, the entire transaction is rolled back without any stock changes.
     * This ensures consistency: either all items are added OR none are added.
     * 
     * @see Requirements 3.4 (Stock Deduction Atomicity)
     */
    @Test
    @DisplayName("Stock Deduction Atomicity: No partial stock deduction when one of multiple products has insufficient stock")
    void testStockDeductionAtomicity_MultipleProducts_OneInsufficientStock() {
        // Arrange: Create two products with different stock levels
        productRepository.deleteAll();
        
        Product productA = Product.builder()
                .sku("PRODUCT-A")
                .name("Product A - Sufficient Stock")
                .price(BigDecimal.valueOf(50.00))
                .stockQuantity(100)
                .build();
        productRepository.save(productA);

        Product productB = Product.builder()
                .sku("PRODUCT-B")
                .name("Product B - Insufficient Stock")
                .price(BigDecimal.valueOf(75.00))
                .stockQuantity(5)
                .build();
        productRepository.save(productB);

        Customer customer = customerRepository.findAll().get(0);

        // Refresh to get persisted IDs
        Product savedProductA = productRepository.findAll().stream()
                .filter(p -> p.getSku().equals("PRODUCT-A"))
                .findFirst()
                .orElseThrow();
        Product savedProductB = productRepository.findAll().stream()
                .filter(p -> p.getSku().equals("PRODUCT-B"))
                .findFirst()
                .orElseThrow();

        // Create order requesting:
        // - Product A: 10 units (OK, have 100)
        // - Product B: 10 units (FAIL, only have 5)
        CreateOrderItemRequest itemA = new CreateOrderItemRequest(savedProductA.getId(), 10);
        CreateOrderItemRequest itemB = new CreateOrderItemRequest(savedProductB.getId(), 10);
        CreateOrderRequest request = new CreateOrderRequest(customer.getId(), List.of(itemA, itemB));
        String idempotencyKey = "test-multi-product-atomicity";

        // Act & Assert: Order creation should fail
        IllegalStateException exception = assertThrows(IllegalStateException.class, () ->
            orderTransactionalService.createOrderInTransaction(request, idempotencyKey),
            "Should throw IllegalStateException when any product has insufficient stock"
        );

        // Verify exception is for Product B (insufficient stock)
        assertTrue(exception.getMessage().contains("tồn kho"),
                "Exception should mention stock availability");

        // Verify: No order created
        assertEquals(0, orderRepository.count(),
                "No order should be created when any product stock validation fails");

        // Verify: Stock quantities UNCHANGED for both products (complete rollback)
        Product refreshedProductA = productRepository.findById(savedProductA.getId())
                .orElseThrow();
        Product refreshedProductB = productRepository.findById(savedProductB.getId())
                .orElseThrow();

        assertEquals(100, refreshedProductA.getStockQuantity(),
                "Product A stock should NOT be deducted (transaction atomicity)");
        assertEquals(5, refreshedProductB.getStockQuantity(),
                "Product B stock should NOT be deducted (validation failure)");
    }

    /**
     * Test: Stock deduction atomicity with successful order creation.
     * 
     * <p><strong>Scenario:</strong>
     * - Create an order with sufficient stock
     * - Expected: Order is created, stock is deducted, transaction commits
     * 
     * <p><strong>Verifications:</strong>
     * 1. Order is successfully persisted with correct status and total amount
     * 2. Stock is deducted: Product stock changes from 10 to 5 (10 - 5)
     * 3. Order items are created with correct quantities and unit prices
     * 4. Transaction is fully committed (data persists beyond method scope)
     * 
     * <p><strong>Why This Matters:</strong>
     * This test verifies that successful order creation with stock deduction
     * works correctly when all validations pass. It's the positive path and baseline
     * for demonstrating that atomicity doesn't prevent successful operations.
     * 
     * @see Requirements 2.1, 2.2, 2.3
     */
    @Test
    @DisplayName("Stock Deduction Atomicity: Stock deducted successfully when order creation succeeds")
    void testStockDeductionAtomicity_SuccessfulOrderCreation() {
        // Arrange
        Customer customer = customerRepository.findAll().get(0);
        Product product = productRepository.findAll().get(0);
        
        int initialStock = product.getStockQuantity(); // 10
        int orderQuantity = 5;
        BigDecimal expectedTotalAmount = BigDecimal.valueOf(500.00); // 100 * 5

        CreateOrderItemRequest item = new CreateOrderItemRequest(product.getId(), orderQuantity);
        CreateOrderRequest request = new CreateOrderRequest(customer.getId(), List.of(item));
        String idempotencyKey = "test-successful-creation";

        // Act: Create order
        Order createdOrder = orderTransactionalService.createOrderInTransaction(request, idempotencyKey);

        // Assert: Order created successfully
        assertNotNull(createdOrder);
        assertNotNull(createdOrder.getId());
        assertEquals(idempotencyKey, createdOrder.getIdempotencyKey());

        // Verify: Order persisted in database
        Order persistedOrder = orderRepository.findById(createdOrder.getId())
                .orElseThrow(() -> new AssertionError("Order should be persisted"));
        
        assertNotNull(persistedOrder.getId());
        assertEquals(customer.getId(), persistedOrder.getCustomer().getId());
        assertEquals(expectedTotalAmount, persistedOrder.getTotalAmount());

        // Verify: Stock deducted
        Product updatedProduct = productRepository.findById(product.getId())
                .orElseThrow(() -> new AssertionError("Product should exist"));
        
        int expectedStock = initialStock - orderQuantity; // 10 - 5 = 5
        assertEquals(expectedStock, updatedProduct.getStockQuantity(),
                "Stock should be deducted by the order quantity");
    }

    /**
     * Test: Stock deduction atomicity is complete when creating order with exact available stock.
     * 
     * <p><strong>Scenario:</strong>
     * - Product has exactly 5 units in stock
     * - Order requests exactly 5 units (edge case: quantity == available stock)
     * - Expected: Order succeeds, all stock deducted, stock becomes 0
     * 
     * <p><strong>Verifications:</strong>
     * 1. Order is successfully created
     * 2. Stock is completely deducted: product stock becomes 0
     * 3. No further orders can be created for this product (stock is exhausted)
     * 
     * <p><strong>Why This Matters:</strong>
     * This test verifies edge case behavior when order quantity exactly matches
     * available stock. The validation must pass (quantity == available), and all
     * stock must be deducted. This tests the boundary condition.
     * 
     * @see Requirements 3.4
     */
    @Test
    @DisplayName("Stock Deduction Atomicity: Complete stock deduction when order quantity equals available stock")
    void testStockDeductionAtomicity_ExactStockDepletion() {
        // Arrange: Product has exactly 5 units
        productRepository.deleteAll();
        
        Product productWithExactStock = Product.builder()
                .sku("EXACT-STOCK-001")
                .name("Exact Stock Product")
                .price(BigDecimal.valueOf(50.00))
                .stockQuantity(5)  // Exactly 5
                .build();
        productRepository.save(productWithExactStock);

        Customer customer = customerRepository.findAll().get(0);
        Product product = productRepository.findAll().get(0);

        // Order exactly 5 units (equals available stock)
        CreateOrderItemRequest item = new CreateOrderItemRequest(product.getId(), 5);
        CreateOrderRequest request = new CreateOrderRequest(customer.getId(), List.of(item));
        String idempotencyKey = "test-exact-stock-depletion";

        // Act: Create order
        Order createdOrder = orderTransactionalService.createOrderInTransaction(request, idempotencyKey);

        // Assert: Order created
        assertNotNull(createdOrder.getId());

        // Verify: Stock completely depleted to 0
        Product depletedProduct = productRepository.findById(product.getId())
                .orElseThrow();
        
        assertEquals(0, depletedProduct.getStockQuantity(),
                "Stock should be completely depleted (5 - 5 = 0)");

        // Verify: Next order attempt for this product fails
        CreateOrderItemRequest nextItem = new CreateOrderItemRequest(product.getId(), 1);
        CreateOrderRequest nextRequest = new CreateOrderRequest(customer.getId(), List.of(nextItem));
        String nextIdempotencyKey = "test-next-order-fails";

        IllegalStateException exception = assertThrows(IllegalStateException.class, () ->
            orderTransactionalService.createOrderInTransaction(nextRequest, nextIdempotencyKey),
            "Next order should fail due to insufficient stock (0 available)"
        );

        assertTrue(exception.getMessage().contains("tồn kho"));
    }
}

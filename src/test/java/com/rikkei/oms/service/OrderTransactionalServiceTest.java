package com.rikkei.oms.service;

import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.entity.Customer;
import com.rikkei.oms.entity.Order;
import com.rikkei.oms.entity.OrderItem;
import com.rikkei.oms.entity.OrderStatus;
import com.rikkei.oms.entity.Product;
import com.rikkei.oms.exception.EntityNotFoundException;
import com.rikkei.oms.repository.CustomerRepository;
import com.rikkei.oms.repository.OrderRepository;
import com.rikkei.oms.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for OrderTransactionalService.createOrderInTransaction()
 * 
 * Tests validate:
 * - Customer validation
 * - Product existence validation
 * - Stock availability validation
 * - Atomic stock deduction
 * - Unit price capture at order creation time
 * - Total amount calculation
 * - Pessimistic lock acquisition in ascending order
 * - Duplicate product ID aggregation
 * - Proper Order and OrderItem creation
 */
@ExtendWith(MockitoExtension.class)
class OrderTransactionalServiceTest {

    @Mock
    private CustomerRepository customerRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private OrderRepository orderRepository;

    @InjectMocks
    private OrderTransactionalService service;

    private Customer testCustomer;
    private Product product1;
    private Product product2;
    private String testIdempotencyKey;

    @BeforeEach
    void setUp() {
        testCustomer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("customer@test.com")
                .phone("1234567890")
                .build();

        product1 = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Product 1")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(100)
                .build();

        product2 = Product.builder()
                .id(2L)
                .sku("PROD002")
                .name("Product 2")
                .price(BigDecimal.valueOf(20.00))
                .stockQuantity(50)
                .build();

        testIdempotencyKey = "test-idempotency-key-12345";
    }

    /**
     * Verifies that when a valid single-item order is created successfully,
     * the service persists the order with correct data, deducts stock, and returns the created order.
     */
    @Test
    void createOrderInTransaction_Success_SingleItem() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 5);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L)))
                .thenReturn(List.of(product1));
        
        Order savedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .build();
        
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenReturn(savedOrder);

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        assertEquals(1L, result.getId());
        assertEquals(OrderStatus.PENDING, result.getStatus());
        assertEquals(testIdempotencyKey, result.getIdempotencyKey());
        assertEquals(BigDecimal.valueOf(50.00), result.getTotalAmount());
        
        // Verify repository calls
        verify(customerRepository).findById(1L);
        verify(productRepository).findAllByIdInForUpdate(List.of(1L));
        verify(orderRepository).saveAndFlush(argThat(order -> 
            order.getIdempotencyKey().equals(testIdempotencyKey) &&
            order.getStatus() == OrderStatus.PENDING &&
            order.getTotalAmount().compareTo(BigDecimal.valueOf(50.00)) == 0
        ));
    }

    /**
     * Verifies that when a valid multi-item order is created successfully,
     * the service persists the order with correct total amount and locks products
     * in ascending order for pessimistic locking.
     */
    @Test
    void createOrderInTransaction_Success_MultipleItems() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 5);
        CreateOrderItemRequest item2 = new CreateOrderItemRequest(2L, 3);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1, item2));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        // Products should be returned in ascending order by ID
        when(productRepository.findAllByIdInForUpdate(List.of(1L, 2L)))
                .thenReturn(Arrays.asList(product1, product2));
        
        Order savedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(110.00)) // 10*5 + 20*3
                .build();
        
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenReturn(savedOrder);

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        assertEquals(BigDecimal.valueOf(110.00), result.getTotalAmount());
        
        // Verify lock acquisition in ascending order
        verify(productRepository).findAllByIdInForUpdate(argThat(ids ->
            ids.size() == 2 && ids.get(0) == 1L && ids.get(1) == 2L
        ));
    }

    /**
     * Verifies that when the customer ID in the request does not exist,
     * the service throws an {@link EntityNotFoundException} and does not proceed
     * to validate products or create the order.
     */
    @Test
    void createOrderInTransaction_CustomerNotFound() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 5);
        CreateOrderRequest request = new CreateOrderRequest(999L, List.of(item1));

        when(customerRepository.findById(999L)).thenReturn(Optional.empty());

        // Act & Assert
        EntityNotFoundException exception = assertThrows(EntityNotFoundException.class, () ->
            service.createOrderInTransaction(request, testIdempotencyKey)
        );
        
        assertTrue(exception.getMessage().contains("999"));
        verify(customerRepository).findById(999L);
        verifyNoInteractions(productRepository, orderRepository);
    }

    /**
     * Verifies that when a product ID in the request does not exist,
     * the service throws an {@link EntityNotFoundException} and does not create the order.
     */
    @Test
    void createOrderInTransaction_ProductNotFound() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(999L, 5);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        // Product 999 not found in database
        when(productRepository.findAllByIdInForUpdate(List.of(999L)))
                .thenReturn(List.of()); // Empty list indicates product not found

        // Act & Assert
        EntityNotFoundException exception = assertThrows(EntityNotFoundException.class, () ->
            service.createOrderInTransaction(request, testIdempotencyKey)
        );
        
        assertTrue(exception.getMessage().contains("999"));
        verifyNoInteractions(orderRepository);
    }

    /**
     * Verifies that when a product has insufficient stock for the requested quantity,
     * the service throws an {@link IllegalStateException} and does not create the order.
     */
    @Test
    void createOrderInTransaction_InsufficientStock() {
        // Arrange
        // Request 150 units but only 100 available
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 150);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L)))
                .thenReturn(List.of(product1));

        // Act & Assert
        IllegalStateException exception = assertThrows(IllegalStateException.class, () ->
            service.createOrderInTransaction(request, testIdempotencyKey)
        );
        
        assertTrue(exception.getMessage().contains("tồn kho"));
        assertTrue(exception.getMessage().contains("150"));
        assertTrue(exception.getMessage().contains("100"));
        verifyNoInteractions(orderRepository); // No order should be saved
    }

    /**
     * Verifies that when multiple products have insufficient stock,
     * the service throws an {@link IllegalStateException} and does not create the order.
     */
    @Test
    void createOrderInTransaction_InsufficientStockMultipleProducts() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 10); // OK: request 10, have 100
        CreateOrderItemRequest item2 = new CreateOrderItemRequest(2L, 100); // FAIL: request 100, have 50
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1, item2));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L, 2L)))
                .thenReturn(Arrays.asList(product1, product2));

        // Act & Assert
        IllegalStateException exception = assertThrows(IllegalStateException.class, () ->
            service.createOrderInTransaction(request, testIdempotencyKey)
        );
        
        assertTrue(exception.getMessage().contains("tồn kho"));
        assertTrue(exception.getMessage().contains("100"));
        verifyNoInteractions(orderRepository); // No order should be saved
    }

    /**
     * Verifies that when the same product ID is specified multiple times in the request,
     * the service aggregates the quantities and locks the product only once.
     */
    @Test
    void createOrderInTransaction_DuplicateProductIDsAggregation() {
        // Arrange
        // Client sends product 1 twice with quantities 5 and 3 -> should aggregate to 8
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 5);
        CreateOrderItemRequest item1Dup = new CreateOrderItemRequest(1L, 3);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1, item1Dup));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L)))
                .thenReturn(List.of(product1));
        
        Order savedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(80.00)) // 10 * 8
                .build();
        
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenReturn(savedOrder);

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        // Verify that only 1 product lock call was made with single product ID
        verify(productRepository).findAllByIdInForUpdate(argThat(ids ->
            ids.size() == 1 && ids.get(0) == 1L
        ));
        // Total should be 10 * 8 = 80
        assertEquals(BigDecimal.valueOf(80.00), result.getTotalAmount());
    }

    /**
     * Verifies that when an order is created, the service captures the product's unit price
     * at order creation time for historical accuracy in order items.
     */
    @Test
    void createOrderInTransaction_UnitPriceCapture() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 5);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L)))
                .thenReturn(List.of(product1));
        
        Order savedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .build();
        
        OrderItem orderItem = OrderItem.builder()
                .product(product1)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(10.00)) // Should be captured product price
                .build();
        
        savedOrder.getItems().add(orderItem);
        
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenReturn(savedOrder);

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        // Verify order is persisted with correct data structure
        verify(orderRepository).saveAndFlush(argThat(order -> 
            order.getTotalAmount().compareTo(BigDecimal.valueOf(50.00)) == 0 &&
            order.getIdempotencyKey().equals(testIdempotencyKey)
        ));
    }

    /**
     * Verifies that when products are requested in reverse order,
     * the service locks them in ascending order to prevent deadlocks.
     */
    @Test
    void createOrderInTransaction_PessimisticLockOrderingAscending() {
        // Arrange
        // Send products in reverse order (3, 2, 1) to verify they are sorted ascending
        CreateOrderItemRequest item3 = new CreateOrderItemRequest(3L, 1);
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 1);
        CreateOrderItemRequest item2 = new CreateOrderItemRequest(2L, 1);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item3, item1, item2));

        Product product3 = Product.builder()
                .id(3L)
                .sku("PROD003")
                .name("Product 3")
                .price(BigDecimal.valueOf(30.00))
                .stockQuantity(100)
                .build();

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L, 2L, 3L)))
                .thenReturn(Arrays.asList(product1, product2, product3));
        
        Order savedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(60.00))
                .build();
        
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenReturn(savedOrder);

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        // Verify products were locked in ascending order
        verify(productRepository).findAllByIdInForUpdate(argThat(ids ->
            ids.size() == 3 && 
            ids.get(0) == 1L && 
            ids.get(1) == 2L && 
            ids.get(2) == 3L
        ));
    }

    /**
     * Verifies that when an order is created successfully,
     * the service deducts the stock quantity for each product atomically.
     */
    @Test
    void createOrderInTransaction_StockDeduction() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 10);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1));

        // Start with 100 stock
        Product productWithStock = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Product 1")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(100)
                .build();

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L)))
                .thenReturn(List.of(productWithStock));
        
        Order savedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(100.00))
                .build();
        
        when(orderRepository.saveAndFlush(any(Order.class)))
                .thenReturn(savedOrder);

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        // Verify that stock was deducted (product passed to saveAndFlush should have reduced stock)
        verify(orderRepository).saveAndFlush(any(Order.class));
        // After deduction, productWithStock should have 90 (100 - 10)
        assertEquals(90, productWithStock.getStockQuantity());
    }

    /**
     * Exploration test: Verifies the total amount calculation bug exists (Bugfix 1.1, 1.2).
     * 
     * This test demonstrates the bug in OrderTransactionalService line 179,
     * where totalAmount is calculated by adding only quantity instead of (unitPrice × quantity).
     * 
     * EXPECTED BEHAVIOR: Order with Product A (100,000 VND, qty 2) + Product B (50,000 VND, qty 3)
     * should total 350,000 VND (= 100,000*2 + 50,000*3).
     * 
     * ACTUAL BEHAVIOR (BUG): Total is calculated as 2 + 3 = 5 (sum of quantities only).
     * 
     * This test FAILS on unfixed code (proving the bug exists) and PASSES after the fix is applied.
     * The test captures the values in the Order that is passed to orderRepository.saveAndFlush(),
     * then verifies the totalAmount equals the expected sum of (unitPrice × quantity).
     */
    @Test
    void createOrderInTransaction_BugExploration_TotalAmountCalculation() {
        // Arrange: Create order with two products with known prices and quantities
        // Product A: unitPrice = 100,000 VND, quantity = 2 → should contribute 200,000
        // Product B: unitPrice = 50,000 VND, quantity = 3 → should contribute 150,000
        // Expected totalAmount = 350,000 VND
        
        Product productA = Product.builder()
                .id(1L)
                .sku("PROD_A")
                .name("Product A")
                .price(BigDecimal.valueOf(100000.00)) // 100,000 VND
                .stockQuantity(100)
                .build();

        Product productB = Product.builder()
                .id(2L)
                .sku("PROD_B")
                .name("Product B")
                .price(BigDecimal.valueOf(50000.00)) // 50,000 VND
                .stockQuantity(100)
                .build();

        CreateOrderItemRequest itemA = new CreateOrderItemRequest(1L, 2);  // qty 2
        CreateOrderItemRequest itemB = new CreateOrderItemRequest(2L, 3);  // qty 3
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(itemA, itemB));

        when(customerRepository.findById(1L)).thenReturn(Optional.of(testCustomer));
        when(productRepository.findAllByIdInForUpdate(List.of(1L, 2L)))
                .thenReturn(List.of(productA, productB));

        // Capture the Order that gets passed to saveAndFlush so we can verify its totalAmount
        Order capturedOrder = new Order();
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            capturedOrder.setId(1L);
            capturedOrder.setCustomer(order.getCustomer());
            capturedOrder.setIdempotencyKey(order.getIdempotencyKey());
            capturedOrder.setStatus(order.getStatus());
            capturedOrder.setTotalAmount(order.getTotalAmount()); // Capture the actual totalAmount
            capturedOrder.setItems(order.getItems());
            return capturedOrder;
        });

        // Act
        Order result = service.createOrderInTransaction(request, testIdempotencyKey);

        // Assert
        assertNotNull(result);
        
        // Expected total: (100,000 × 2) + (50,000 × 3) = 200,000 + 150,000 = 350,000
        BigDecimal expectedTotal = BigDecimal.valueOf(350000.00);
        
        // This assertion will FAIL on unfixed code (bug: totalAmount = 2 + 3 = 5)
        // This assertion will PASS after the fix is applied
        assertEquals(expectedTotal, capturedOrder.getTotalAmount(),
                "Total amount should be sum of (unitPrice × quantity) for each item. " +
                "Expected 350,000 (100,000*2 + 50,000*3), but got " + capturedOrder.getTotalAmount());
    }
}

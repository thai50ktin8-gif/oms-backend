package com.rikkei.oms.service;

import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.dto.OrderResponse;
import com.rikkei.oms.entity.Customer;
import com.rikkei.oms.entity.Order;
import com.rikkei.oms.entity.OrderItem;
import com.rikkei.oms.entity.OrderStatus;
import com.rikkei.oms.entity.Product;
import com.rikkei.oms.exception.EntityNotFoundException;
import com.rikkei.oms.repository.OrderRepository;
import com.rikkei.oms.service.aws.S3InvoiceService;
import com.rikkei.oms.service.aws.SqsOrderEventPublisher;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for OrderService including createOrder() and updateOrderStatus() operations.
 * 
 * Tests for createOrder() validate:
 * - Fast-path: existing order returned without re-processing
 * - New order creation with successful transaction
 * - Race condition handling: DataIntegrityViolationException caught and existing order returned
 * - Idempotency guarantees: same order returned on duplicate key
 * - Proper exception propagation for validation errors
 * - Stock deduction only once on idempotent retry
 * 
 * Tests for updateOrderStatus() validate:
 * - All valid state transitions (PENDING→CONFIRMED, PENDING→CANCELLED, CONFIRMED→SHIPPED, etc.)
 * - Terminal state prevention (DELIVERED and CANCELLED reject all transitions)
 * - Self-transition rejection
 * - Invalid status value rejection
 * - Stock restoration on cancellation from PENDING or CONFIRMED
 * - No stock restoration on cancellation from SHIPPED or DELIVERED
 * - Order not found exception
 * - Invalid transition rejection
 * 
 * Requirements: 2.1-2.6, 3.1-3.16, 5.1-5.5
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private S3InvoiceService s3InvoiceService;

    @Mock
    private SqsOrderEventPublisher sqsOrderEventPublisher;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderTransactionalService orderTransactionalService;

    @InjectMocks
    private OrderService service;

    private Customer testCustomer;
    private Product testProduct;
    private String testIdempotencyKey;
    private CreateOrderRequest testRequest;

    @BeforeEach
    void setUp() {
        testCustomer = Customer.builder()
                .id(1L)
                .name("Test Customer")
                .email("customer@test.com")
                .phone("1234567890")
                .build();

        testProduct = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Test Product")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(100)
                .build();

        testIdempotencyKey = "test-idempotency-key-12345";
        testRequest = new CreateOrderRequest(1L, List.of(new CreateOrderItemRequest(1L, 5)));
    }

    /**
     * Verifies that when an order with an existing idempotency key is requested,
     * the service returns the cached order without re-processing or deducting stock again.
     */
    @Test
    void createOrder_FastPath_ExistingOrderReturned() {
        // Arrange: Order already exists with same idempotency key
        Order existingOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.of(existingOrder));

        // Act: Create order with existing idempotency key
        OrderResponse result = service.createOrder(testRequest, testIdempotencyKey);

        // Assert: Existing order returned without calling transactional service
        assertNotNull(result);
        assertEquals(1L, result.id());
        assertEquals(1L, result.customerId());
        assertEquals("PENDING", result.status());
        assertEquals(BigDecimal.valueOf(50.00), result.totalAmount());

        // Verify that transactional service was NOT called (fast-path)
        verify(orderTransactionalService, never()).createOrderInTransaction(any(), anyString());
    }

    /**
     * Verifies that when a new order is created successfully,
     * the transactional service is called and the order is returned with correct data.
     */
    @Test
    void createOrder_NewOrder_SuccessfulCreation() {
        // Arrange: Order doesn't exist yet
        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty());

        Order createdOrder = Order.builder()
                .id(2L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        when(orderTransactionalService.createOrderInTransaction(testRequest, testIdempotencyKey))
                .thenReturn(createdOrder);

        // Act: Create new order
        OrderResponse result = service.createOrder(testRequest, testIdempotencyKey);

        // Assert: New order created and returned
        assertNotNull(result);
        assertEquals(2L, result.id());
        assertEquals("PENDING", result.status());
        assertEquals(BigDecimal.valueOf(50.00), result.totalAmount());

        // Verify that transactional service was called
        verify(orderTransactionalService).createOrderInTransaction(testRequest, testIdempotencyKey);
    }

    /**
     * Verifies that when a race condition occurs (two threads try to create the same order),
     * the service catches the {@link DataIntegrityViolationException} and returns the
     * already-created order, ensuring idempotent behavior.
     */
    @Test
    void createOrder_RaceCondition_ExistingOrderReturned() {
        // Arrange: First call finds no existing order, but creation throws DataIntegrityViolationException
        // (indicating another thread inserted the same idempotency key)
        Order raceConditionOrder = Order.builder()
                .id(3L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty()) // First call: no existing order
                .thenReturn(Optional.of(raceConditionOrder)); // Second call after DataIntegrityViolationException

        DataIntegrityViolationException dataIntegrityEx = new DataIntegrityViolationException(
                "Unique constraint violation on idempotency_key"
        );
        when(orderTransactionalService.createOrderInTransaction(testRequest, testIdempotencyKey))
                .thenThrow(dataIntegrityEx);

        // Act: Create order, which will trigger race condition handling
        OrderResponse result = service.createOrder(testRequest, testIdempotencyKey);

        // Assert: Order from race condition is returned (not thrown)
        assertNotNull(result);
        assertEquals(3L, result.id());
        assertEquals("PENDING", result.status());
        assertEquals(BigDecimal.valueOf(50.00), result.totalAmount());

        // Verify that findByIdempotencyKey was called twice (before and after exception)
        verify(orderRepository, times(2)).findByIdempotencyKey(testIdempotencyKey);
        verify(orderTransactionalService).createOrderInTransaction(testRequest, testIdempotencyKey);
    }

    /**
     * Verifies that when a race condition occurs but the order cannot be found
     * after the {@link DataIntegrityViolationException}, an {@link IllegalStateException}
     * is thrown with the original exception as the cause.
     */
    @Test
    void createOrder_RaceCondition_OrderNotFoundAfterException_ThrowsException() {
        // Arrange: Race condition occurs but order still not found after exception
        // (should not occur in normal operation, but we handle it)
        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty()); // Both calls return empty

        DataIntegrityViolationException dataIntegrityEx = new DataIntegrityViolationException(
                "Unique constraint violation on idempotency_key"
        );
        when(orderTransactionalService.createOrderInTransaction(testRequest, testIdempotencyKey))
                .thenThrow(dataIntegrityEx);

        // Act & Assert: Exception is rethrown as IllegalStateException with cause
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.createOrder(testRequest, testIdempotencyKey)
        );

        assertTrue(ex.getMessage().contains("Order not found after race condition handling"));
        assertEquals(dataIntegrityEx, ex.getCause());
    }

    /**
     * Verifies that when the customer in the request is not found,
     * the service propagates the {@link EntityNotFoundException} from the transactional service.
     */
    @Test
    void createOrder_CustomerNotFound_ThrowsEntityNotFoundException() {
        // Arrange: Customer not found error from transactional service
        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty());

        EntityNotFoundException customerNotFoundEx = new EntityNotFoundException("Không tìm thấy khách hàng ID: 1");
        when(orderTransactionalService.createOrderInTransaction(testRequest, testIdempotencyKey))
                .thenThrow(customerNotFoundEx);

        // Act & Assert: Exception propagated as-is
        EntityNotFoundException ex = assertThrows(EntityNotFoundException.class, () ->
                service.createOrder(testRequest, testIdempotencyKey)
        );

        assertEquals("Không tìm thấy khách hàng ID: 1", ex.getMessage());
    }

    /**
     * Verifies that when a product in the request is not found,
     * the service propagates the {@link EntityNotFoundException} from the transactional service.
     */
    @Test
    void createOrder_ProductNotFound_ThrowsEntityNotFoundException() {
        // Arrange: Product not found error from transactional service
        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty());

        EntityNotFoundException productNotFoundEx = new EntityNotFoundException("Không tìm thấy sản phẩm ID: 999");
        when(orderTransactionalService.createOrderInTransaction(testRequest, testIdempotencyKey))
                .thenThrow(productNotFoundEx);

        // Act & Assert: Exception propagated as-is
        EntityNotFoundException ex = assertThrows(EntityNotFoundException.class, () ->
                service.createOrder(testRequest, testIdempotencyKey)
        );

        assertEquals("Không tìm thấy sản phẩm ID: 999", ex.getMessage());
    }

    /**
     * Verifies that when a product has insufficient stock,
     * the service propagates the {@link IllegalStateException} from the transactional service.
     */
    @Test
    void createOrder_InsufficientStock_ThrowsIllegalStateException() {
        // Arrange: Stock insufficient error from transactional service
        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty());

        IllegalStateException insufficientStockEx = new IllegalStateException(
                "Không đủ tồn kho cho sản phẩm 'Test Product' (ID: 1). Yêu cầu: 150, Có sẵn: 100"
        );
        when(orderTransactionalService.createOrderInTransaction(testRequest, testIdempotencyKey))
                .thenThrow(insufficientStockEx);

        // Act & Assert: Exception propagated as-is
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.createOrder(testRequest, testIdempotencyKey)
        );

        assertTrue(ex.getMessage().contains("Không đủ tồn kho"));
    }

    /**
     * Verifies that when an existing order is found by idempotency key,
     * the service returns the order response wrapped in an {@link Optional}.
     */
    @Test
    void findExistingOrder_OrderExists_ReturnsOrderResponse() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .idempotencyKey(testIdempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.of(order));

        // Act
        Optional<OrderResponse> result = service.findExistingOrder(testIdempotencyKey);

        // Assert
        assertTrue(result.isPresent());
        assertEquals(1L, result.get().id());
        assertEquals("PENDING", result.get().status());
        verify(orderRepository).findByIdempotencyKey(testIdempotencyKey);
    }

    /**
     * Verifies that when no order exists with the given idempotency key,
     * the service returns an empty {@link Optional}.
     */
    @Test
    void findExistingOrder_OrderNotExists_ReturnsEmpty() {
        // Arrange
        when(orderRepository.findByIdempotencyKey(testIdempotencyKey))
                .thenReturn(Optional.empty());

        // Act
        Optional<OrderResponse> result = service.findExistingOrder(testIdempotencyKey);

        // Assert
        assertFalse(result.isPresent());
        verify(orderRepository).findByIdempotencyKey(testIdempotencyKey);
    }

    // ===== TESTS FOR updateOrderStatus =====

    /**
     * Verifies that a valid status transition from {@code PENDING} to {@code CONFIRMED}
     * succeeds, persists the updated status, and returns the updated order response.
     */
    @Test
    void updateOrderStatus_ValidTransition_PendingToConfirmed() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        Order updatedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(order.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // Act
        OrderResponse result = service.updateOrderStatus(1L, "CONFIRMED");

        // Assert
        assertNotNull(result);
        assertEquals(1L, result.id());
        assertEquals("CONFIRMED", result.status());
        verify(orderRepository).findById(1L);
        verify(orderRepository).save(argThat(o -> o.getStatus() == OrderStatus.CONFIRMED));
    }

    /**
     * Verifies that a valid status transition from {@code CONFIRMED} to {@code SHIPPED}
     * succeeds, persists the updated status, and returns the updated order response.
     */
    @Test
    void updateOrderStatus_ValidTransition_ConfirmedToShipped() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        Order updatedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.SHIPPED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(order.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // Act
        OrderResponse result = service.updateOrderStatus(1L, "SHIPPED");

        // Assert
        assertNotNull(result);
        assertEquals("SHIPPED", result.status());
        verify(orderRepository).save(argThat(o -> o.getStatus() == OrderStatus.SHIPPED));
    }

    /**
     * Verifies that a valid status transition from {@code SHIPPED} to {@code DELIVERED}
     * succeeds, persists the updated status, and returns the updated order response.
     */
    @Test
    void updateOrderStatus_ValidTransition_ShippedToDelivered() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.SHIPPED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        Order updatedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.DELIVERED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(order.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // Act
        OrderResponse result = service.updateOrderStatus(1L, "DELIVERED");

        // Assert
        assertNotNull(result);
        assertEquals("DELIVERED", result.status());
        verify(orderRepository).save(argThat(o -> o.getStatus() == OrderStatus.DELIVERED));
    }

    /**
     * Verifies that a valid status transition from {@code PENDING} to {@code CANCELLED}
     * restores the stock quantity and persists the updated status.
     */
    @Test
    void updateOrderStatus_ValidTransition_PendingToCancelled() {
        // Arrange
        Product product = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Test Product")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(90) // Already deducted by 10
                .build();

        OrderItem orderItem = OrderItem.builder()
                .id(1L)
                .product(product)
                .quantity(10)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(100.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of(orderItem))
                .build();

        Order updatedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CANCELLED)
                .totalAmount(BigDecimal.valueOf(100.00))
                .createdAt(order.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .items(List.of(orderItem))
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // Act
        OrderResponse result = service.updateOrderStatus(1L, "CANCELLED");

        // Assert
        assertNotNull(result);
        assertEquals("CANCELLED", result.status());
        // Verify stock was restored (90 + 10 = 100)
        assertEquals(100, product.getStockQuantity());
        verify(orderRepository).save(argThat(o -> o.getStatus() == OrderStatus.CANCELLED));
    }

    /**
     * Verifies that a valid status transition from {@code CONFIRMED} to {@code CANCELLED}
     * restores the stock quantity and persists the updated status.
     */
    @Test
    void updateOrderStatus_ValidTransition_ConfirmedToCancelled() {
        // Arrange
        Product product = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Test Product")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(85) // Already deducted by 15
                .build();

        OrderItem orderItem = OrderItem.builder()
                .id(1L)
                .product(product)
                .quantity(15)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(150.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of(orderItem))
                .build();

        Order updatedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CANCELLED)
                .totalAmount(BigDecimal.valueOf(150.00))
                .createdAt(order.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .items(List.of(orderItem))
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // Act
        OrderResponse result = service.updateOrderStatus(1L, "CANCELLED");

        // Assert
        assertNotNull(result);
        assertEquals("CANCELLED", result.status());
        // Verify stock was restored (85 + 15 = 100)
        assertEquals(100, product.getStockQuantity());
        verify(orderRepository).save(argThat(o -> o.getStatus() == OrderStatus.CANCELLED));
    }

    /**
     * Verifies that an invalid status transition (from {@code SHIPPED} to {@code PENDING})
     * is rejected with an {@link IllegalStateException} and no database changes occur.
     */
    @Test
    void updateOrderStatus_InvalidTransition_ShippedToPending() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.SHIPPED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.updateOrderStatus(1L, "PENDING")
        );

        assertTrue(ex.getMessage().contains("Không thể chuyển từ"));
        verifyNoMoreInteractions(orderRepository); // save should not be called
    }

    /**
     * Verifies that a transition from {@code DELIVERED} (terminal state) to any other status
     * is rejected with an {@link IllegalStateException} and no database changes occur.
     */
    @Test
    void updateOrderStatus_InvalidTransition_DeliveredToAny() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.DELIVERED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert: Try to transition from DELIVERED (terminal state)
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.updateOrderStatus(1L, "CANCELLED")
        );

        assertTrue(ex.getMessage().contains("Không thể chuyển từ"));
        verifyNoMoreInteractions(orderRepository); // save should not be called
    }

    /**
     * Verifies that a transition from {@code CANCELLED} (terminal state) to any other status
     * is rejected with an {@link IllegalStateException} and no database changes occur.
     */
    @Test
    void updateOrderStatus_InvalidTransition_CancelledToAny() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CANCELLED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert: Try to transition from CANCELLED (terminal state)
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.updateOrderStatus(1L, "PENDING")
        );

        assertTrue(ex.getMessage().contains("Không thể chuyển từ"));
        verifyNoMoreInteractions(orderRepository); // save should not be called
    }

    /**
     * Verifies that attempting to transition to the same status (self-transition)
     * is rejected with an {@link IllegalStateException} and no database changes occur.
     */
    @Test
    void updateOrderStatus_SelfTransition_Rejected() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert: Try to transition from PENDING to PENDING
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.updateOrderStatus(1L, "PENDING")
        );

        assertTrue(ex.getMessage().contains("Trạng thái mới phải khác trạng thái hiện tại"));
        verifyNoMoreInteractions(orderRepository); // save should not be called
    }

    /**
     * Verifies that an invalid status string (not a valid {@link OrderStatus} enum value)
     * is rejected with an {@link IllegalArgumentException} and no database changes occur.
     */
    @Test
    void updateOrderStatus_InvalidStatusValue_ThrowsIllegalArgumentException() {
        // Arrange
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert: Pass invalid status value
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                service.updateOrderStatus(1L, "INVALID_STATUS")
        );

        assertTrue(ex.getMessage().contains("Trạng thái không hợp lệ"));
        verifyNoMoreInteractions(orderRepository); // save should not be called
    }

    /**
     * Verifies that attempting to update the status of a non-existent order
     * throws an {@link EntityNotFoundException} and no database changes occur.
     */
    @Test
    void updateOrderStatus_OrderNotFound_ThrowsEntityNotFoundException() {
        // Arrange
        when(orderRepository.findById(999L)).thenReturn(Optional.empty());

        // Act & Assert
        EntityNotFoundException ex = assertThrows(EntityNotFoundException.class, () ->
                service.updateOrderStatus(999L, "CONFIRMED")
        );

        assertTrue(ex.getMessage().contains("999"));
        verifyNoMoreInteractions(orderRepository); // save should not be called
    }

    /**
     * Verifies that stock restoration is NOT performed when canceling an order
     * that is in {@code SHIPPED} status (since such a transition is invalid).
     */
    @Test
    void updateOrderStatus_CancellationFromShipped_NoStockRestoration() {
        // Arrange: Cancellation is NOT allowed from SHIPPED status
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.SHIPPED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.updateOrderStatus(1L, "CANCELLED")
        );

        assertTrue(ex.getMessage().contains("Không thể chuyển từ"));
        // Verify no interaction with save (no changes made)
        verifyNoMoreInteractions(orderRepository);
    }

    /**
     * Verifies that stock restoration is NOT performed when canceling an order
     * that is in {@code DELIVERED} status (since such a transition is invalid).
     */
    @Test
    void updateOrderStatus_CancellationFromDelivered_NoStockRestoration() {
        // Arrange: Cancellation is NOT allowed from DELIVERED status
        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.DELIVERED)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of())
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act & Assert
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.updateOrderStatus(1L, "CANCELLED")
        );

        assertTrue(ex.getMessage().contains("Không thể chuyển từ"));
        // Verify no interaction with save
        verifyNoMoreInteractions(orderRepository);
    }

    /**
     * Verifies that when canceling an order with multiple items from {@code PENDING} status,
     * the stock quantity is restored for all products in the order.
     */
    @Test
    void updateOrderStatus_StockRestorationMultipleItems() {
        // Arrange: Multiple items with different quantities
        Product product1 = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Product 1")
                .price(BigDecimal.valueOf(10.00))
                .stockQuantity(90) // Deducted 10
                .build();

        Product product2 = Product.builder()
                .id(2L)
                .sku("PROD002")
                .name("Product 2")
                .price(BigDecimal.valueOf(20.00))
                .stockQuantity(85) // Deducted 15
                .build();

        OrderItem item1 = OrderItem.builder()
                .id(1L)
                .product(product1)
                .quantity(10)
                .unitPrice(BigDecimal.valueOf(10.00))
                .build();

        OrderItem item2 = OrderItem.builder()
                .id(2L)
                .product(product2)
                .quantity(15)
                .unitPrice(BigDecimal.valueOf(20.00))
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(400.00)) // 10*10 + 20*15
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of(item1, item2))
                .build();

        Order updatedOrder = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CANCELLED)
                .totalAmount(BigDecimal.valueOf(400.00))
                .createdAt(order.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .items(List.of(item1, item2))
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // Act
        OrderResponse result = service.updateOrderStatus(1L, "CANCELLED");

        // Assert
        assertNotNull(result);
        assertEquals("CANCELLED", result.status());
        // Verify both products had stock restored
        assertEquals(100, product1.getStockQuantity()); // 90 + 10
        assertEquals(100, product2.getStockQuantity()); // 85 + 15
        verify(orderRepository).save(argThat(o -> o.getStatus() == OrderStatus.CANCELLED));
    }

    // ===== TESTS FOR getOrderDetails =====

    /**
     * Verifies that when order details are retrieved successfully with a single item,
     * the response contains complete order information including customer details,
     * item details with historical unit prices, and correct total amount.
     */
    @Test
    void getOrderDetails_SuccessfulRetrieval_SingleItem() {
        // Arrange
        Product product = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Test Product")
                .price(BigDecimal.valueOf(20.00)) // Current price different from historical
                .stockQuantity(100)
                .build();

        OrderItem orderItem = OrderItem.builder()
                .id(1L)
                .product(product)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(10.00)) // Historical price at order time
                .createdAt(LocalDateTime.now())
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of(orderItem))
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act
        var result = service.getOrderDetails(1L);

        // Assert
        assertNotNull(result);
        assertEquals(1L, result.id());
        assertEquals(1L, result.customerId());
        assertEquals("Test Customer", result.customer().name());
        assertEquals("customer@test.com", result.customer().email());
        assertEquals(1, result.items().size());
        
        var itemDetail = result.items().get(0);
        assertEquals(1L, itemDetail.productId());
        assertEquals("Test Product", itemDetail.productName());
        assertEquals(5, itemDetail.quantity());
        assertEquals(BigDecimal.valueOf(10.00), itemDetail.unitPrice());
        assertEquals(BigDecimal.valueOf(50.00), result.totalAmount());
        
        verify(orderRepository).findById(1L);
    }

    /**
     * Verifies that when order details are retrieved successfully with multiple items,
     * the response contains complete order information including all item details
     * with historical unit prices and correct total amount calculation.
     */
    @Test
    void getOrderDetails_SuccessfulRetrieval_MultipleItems() {
        // Arrange
        Product product1 = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Product 1")
                .price(BigDecimal.valueOf(20.00))
                .stockQuantity(100)
                .build();

        Product product2 = Product.builder()
                .id(2L)
                .sku("PROD002")
                .name("Product 2")
                .price(BigDecimal.valueOf(30.00))
                .stockQuantity(50)
                .build();

        OrderItem item1 = OrderItem.builder()
                .id(1L)
                .product(product1)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(10.00)) // Historical price
                .createdAt(LocalDateTime.now())
                .build();

        OrderItem item2 = OrderItem.builder()
                .id(2L)
                .product(product2)
                .quantity(3)
                .unitPrice(BigDecimal.valueOf(15.00)) // Historical price
                .createdAt(LocalDateTime.now())
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(95.00)) // 10*5 + 15*3
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of(item1, item2))
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act
        var result = service.getOrderDetails(1L);

        // Assert
        assertNotNull(result);
        assertEquals(2, result.items().size());
        assertEquals(BigDecimal.valueOf(95.00), result.totalAmount());
        assertEquals("CONFIRMED", result.status());
        
        // Verify first item
        assertEquals(1L, result.items().get(0).productId());
        assertEquals("Product 1", result.items().get(0).productName());
        assertEquals(5, result.items().get(0).quantity());
        assertEquals(BigDecimal.valueOf(10.00), result.items().get(0).unitPrice());
        
        // Verify second item
        assertEquals(2L, result.items().get(1).productId());
        assertEquals("Product 2", result.items().get(1).productName());
        assertEquals(3, result.items().get(1).quantity());
        assertEquals(BigDecimal.valueOf(15.00), result.items().get(1).unitPrice());
        
        verify(orderRepository).findById(1L);
    }

    /**
     * Verifies that attempting to retrieve details for a non-existent order
     * throws an {@link EntityNotFoundException}.
     */
    @Test
    void getOrderDetails_OrderNotFound() {
        // Arrange
        when(orderRepository.findById(999L)).thenReturn(Optional.empty());

        // Act & Assert
        EntityNotFoundException ex = assertThrows(EntityNotFoundException.class, () ->
                service.getOrderDetails(999L)
        );

        assertTrue(ex.getMessage().contains("999"));
        verify(orderRepository).findById(999L);
    }

    /**
     * Verifies that when retrieving order details, the service returns the historical
     * unit prices captured at order creation time, not the current product prices.
     */
    @Test
    void getOrderDetails_HistoricalPrices_DifferentFromCurrent() {
        // Arrange: Verify that historical prices (unitPrice) are shown, not current product prices
        Product product = Product.builder()
                .id(1L)
                .sku("PROD001")
                .name("Test Product")
                .price(BigDecimal.valueOf(50.00)) // Current price increased significantly
                .stockQuantity(100)
                .build();

        OrderItem orderItem = OrderItem.builder()
                .id(1L)
                .product(product)
                .quantity(5)
                .unitPrice(BigDecimal.valueOf(10.00)) // Historical price at order time (much lower)
                .createdAt(LocalDateTime.now())
                .build();

        Order order = Order.builder()
                .id(1L)
                .customer(testCustomer)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(50.00)) // 10 * 5, based on historical price
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .items(List.of(orderItem))
                .build();

        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        // Act
        var result = service.getOrderDetails(1L);

        // Assert: Verify historical price is shown (10.00), not current price (50.00)
        assertEquals(BigDecimal.valueOf(10.00), result.items().get(0).unitPrice());
        // And total amount should reflect historical prices
        assertEquals(BigDecimal.valueOf(50.00), result.totalAmount());
        
        verify(orderRepository).findById(1L);
    }
}

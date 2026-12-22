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
import static org.mockito.Mockito.*;

/**
 * Unit tests for OrderService.createOrder() with idempotency handling.
 * 
 * Tests validate:
 * - Fast-path: existing order returned without re-processing
 * - New order creation with successful transaction
 * - Race condition handling: DataIntegrityViolationException caught and existing order returned
 * - Idempotency guarantees: same order returned on duplicate key
 * - Proper exception propagation for validation errors
 * - Stock deduction only once on idempotent retry
 * 
 * Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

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
}

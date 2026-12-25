package com.rikkei.oms.service;

import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.dto.CustomerResponse;
import com.rikkei.oms.dto.OrderDetailsResponse;
import com.rikkei.oms.dto.OrderItemDetailResponse;
import com.rikkei.oms.dto.OrderResponse;
import com.rikkei.oms.entity.OrderItem;
import com.rikkei.oms.entity.OrderStatus;
import com.rikkei.oms.entity.Product;
import com.rikkei.oms.event.OrderCreatedEvent;
import com.rikkei.oms.exception.EntityNotFoundException;
import com.rikkei.oms.repository.OrderRepository;
import com.rikkei.oms.service.aws.S3InvoiceService;
import com.rikkei.oms.service.aws.SqsOrderEventPublisher;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Service for order management operations.
 * 
 * This service orchestrates order-related operations including:
 * - Finding existing orders by idempotency key (for duplicate detection)
 * - Creating new orders with idempotency handling
 * - Retrieving order details
 * - Updating order status through the lifecycle
 * 
 * The service delegates transactional order creation to OrderTransactionalService
 * to maintain clear transaction boundaries and facilitate exception handling
 * (catching DataIntegrityViolationException for race condition handling).
 * 
 * <p><strong>Idempotency Handling:</strong>
 * The service implements fast-path caching for duplicate Idempotency-Keys:
 * 1. Check if order already exists by idempotency key (findExistingOrder)
 * 2. If exists, return cached order response immediately (idempotent)
 * 3. If not exists, attempt to create new order
 * 4. If DataIntegrityViolationException occurs (race condition), 
 *    return findExistingOrder result instead of throwing
 * 
 * This pattern ensures that duplicate requests are handled gracefully
 * and that stock is never deducted twice for the same order.
 * 
 * <p><strong>Transaction Management:</strong>
 * - Read operations use {@code @Transactional(readOnly = true)} for optimization
 * - Write operations use separate transaction boundaries in OrderTransactionalService
 * - Service layer delegates to repository and transaction service layers
 * 
 * @see OrderTransactionalService for atomic transactional operations
 * @see OrderRepository for data access
 * @see Requirements 2.1-2.6 for idempotency details
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderTransactionalService orderTransactionalService;

    private final S3InvoiceService s3InvoiceService;
    private final SqsOrderEventPublisher sqsOrderEventPublisher;


    /**
     * Finds an existing order by its idempotency key.
     * 
     * This method implements fast-path caching for duplicate request detection.
     * When a client retries a request with the same Idempotency-Key,
     * this method returns the previously created order response without
     * re-processing the entire order creation workflow.
     * 
     * <p><strong>Purpose:</strong>
     * This method is called at the beginning of order creation flow to detect
     * whether the same request (identified by Idempotency-Key) has already been
     * successfully processed. If so, the original order is returned immediately,
     * providing idempotent behavior and preventing duplicate stock deductions.
     * 
     * <p><strong>Performance:</strong>
     * Uses database UNIQUE index on idempotency_key column for fast O(1) lookup.
     * This fast-path check ensures that retried requests are handled efficiently
     * without unnecessary transactional overhead.
     * 
     * <p><strong>Transaction Management:</strong>
     * Marked with {@code @Transactional(readOnly = true)} to optimize read-only
     * operations:
     * - Disables unnecessary flush mode
     * - Allows database to optimize for read-only queries
     * - Commits transaction immediately after query (no changes to track)
     * - Suitable for idempotency cache lookups
     * 
     * <p><strong>Algorithm:</strong>
     * 1. Query OrderRepository.findByIdempotencyKey(idempotencyKey)
     * 2. If order exists, map it to OrderResponse using mapping logic
     * 3. Return Optional<OrderResponse> with the response or empty
     * 
     * @param idempotencyKey the unique idempotency key from client request header 
     *                       (max 64 characters, enforced at controller layer)
     * 
     * @return Optional containing OrderResponse if order exists with this idempotency key,
     *         or Optional.empty() if no order found
     * 
     * @see OrderRepository#findByIdempotencyKey for database query details
     * @see OrderResponse for response structure
     * @see Requirements 2.4, 2.5 for idempotent response and no stock deduction on retry
     */
    @Transactional(readOnly = true)
    public Optional<OrderResponse> findExistingOrder(String idempotencyKey) {
        return orderRepository.findByIdempotencyKey(idempotencyKey)
                .map(order -> new OrderResponse(
                        order.getId(),
                        order.getCustomer().getId(),
                        order.getStatus().toString(),
                        order.getTotalAmount(),
                        order.getCreatedAt(),
                        order.getUpdatedAt()
                ));
    }

    /**
     * Creates a new order with idempotency handling.
     * 
     * This method implements the complete order creation workflow with built-in
     * idempotency to prevent duplicate orders and multiple stock deductions.
     * 
     * <p><strong>Algorithm:</strong>
     * <ol>
     *   <li>Call findExistingOrder(idempotencyKey) for fast-path duplicate detection
     *   <li>If order already exists, return cached response immediately (idempotent, no stock deduction)
     *   <li>If not exists, attempt createOrderInTransaction() from OrderTransactionalService
     *   <li>If DataIntegrityViolationException is caught:
     *       <ul>
     *         <li>This indicates a race condition where another concurrent request inserted the same idempotency_key
     *         <li>Call findExistingOrder() to retrieve the original order
     *         <li>Return the retrieved order response (idempotent behavior)
     *         <li>If order still not found (should not occur), rethrow exception
     *       </ul>
     *   <li>Return OrderResponse for the successfully created order
     * </ol>
     * 
     * <p><strong>Idempotency Guarantees:</strong>
     * - If the same request (identified by Idempotency-Key) is received twice:
     *   <ul>
     *     <li>First request: creates order and deducts stock
     *     <li>Second request: returns cached order without creating duplicate or deducting stock again
     *   </ul>
     * - If two concurrent requests arrive with the same Idempotency-Key:
     *   <ul>
     *     <li>One succeeds in creating the order
     *     <li>The other gets DataIntegrityViolationException (database UNIQUE constraint)
     *     <li>Both requests return the same OrderResponse
     *     <li>Stock is deducted exactly once
     *   </ul>
     * 
     * <p><strong>Transaction Handling:</strong>
     * - Each call to createOrderInTransaction() runs in its own database transaction
     * - If DataIntegrityViolationException occurs, that transaction is rolled back automatically
     * - The findExistingOrder() call is in a separate read-only transaction
     * - This design ensures atomicity and prevents partial updates
     * 
     * <p><strong>Exception Handling:</strong>
     * - Input validation errors (from request DTOs) are caught by GlobalExceptionHandler
     * - Customer/product not found errors are thrown by OrderTransactionalService
     * - Insufficient stock errors are thrown by OrderTransactionalService
     * - DataIntegrityViolationException (duplicate Idempotency-Key) is caught and handled here
     * 
     * @param request CreateOrderRequest containing customerId and items list
     * @param idempotencyKey the unique idempotency key (max 64 chars) from client request header,
     *                       validated by controller to be non-blank and ≤ 64 characters
     * 
     * @return OrderResponse with the created order details (or cached order on duplicate key)
     * 
     * @throws EntityNotFoundException (from OrderTransactionalService) if customer not found
     * @throws EntityNotFoundException (from OrderTransactionalService) if any product not found
     * @throws IllegalStateException (from OrderTransactionalService) if stock insufficient
     * @throws DataIntegrityViolationException (rethrown from first try catch block) if order not found
     *         after race condition handling (should not occur in normal operation)
     * 
     * @see OrderTransactionalService#createOrderInTransaction for detailed algorithm
     * @see #findExistingOrder for idempotency cache lookup
     * @see Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 2.6
     */
    public OrderResponse createOrder(CreateOrderRequest request, String idempotencyKey) {
        // Step 1 & 2: Fast-path: check if order already exists (idempotency cache lookup)
        // If the same Idempotency-Key was processed before, return cached order immediately
        // without creating a duplicate order or deducting stock again
        Optional<OrderResponse> existing = findExistingOrder(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        // Step 3: Attempt to create new order with separate transaction
        // If this succeeds, the order is persisted with stock deducted atomically
        try {
            var createdOrder = orderTransactionalService.createOrderInTransaction(request, idempotencyKey);

            // DB Transaction đã commit chắc chắn -> Thực hiện xuất hóa đơn S3 & đẩy sự kiện SQS
            OrderCreatedEvent event = new OrderCreatedEvent(
                    createdOrder.getId(),
                    createdOrder.getCustomer().getId(),
                    createdOrder.getStatus().toString(),
                    createdOrder.getTotalAmount(),
                    createdOrder.getCreatedAt(),
                    null
            );
            String s3Key = s3InvoiceService.uploadInvoice(event);
            sqsOrderEventPublisher.publishOrderCreatedEvent(event.withInvoiceS3Key(s3Key));
            
            return new OrderResponse(
                    createdOrder.getId(),
                    createdOrder.getCustomer().getId(),
                    createdOrder.getStatus().toString(),
                    createdOrder.getTotalAmount(),
                    createdOrder.getCreatedAt(),
                    createdOrder.getUpdatedAt()
            );
        } catch (DataIntegrityViolationException ex) {
            // Step 4: Handle race condition - another concurrent thread inserted same Idempotency-Key
            // The database UNIQUE constraint on idempotency_key ensures that if two threads try to insert
            // the same key simultaneously, only one succeeds and the other gets this exception.
            // We catch it here and retrieve the original order that was successfully inserted.
            // This provides idempotent behavior: both concurrent requests return the same order response.
            return findExistingOrder(idempotencyKey)
                    .orElseThrow(() -> new IllegalStateException(
                            "Order not found after race condition handling for idempotency key: " + idempotencyKey,
                            ex
                    ));
        }
    }

    /**
     * Retrieves comprehensive order details including customer and all items.
     * 
     * This method implements the order retrieval workflow with complete order information
     * including customer details, all order items with product information and historical
     * unit prices captured at order creation time.
     * 
     * <p><strong>Algorithm:</strong>
     * <ol>
     *   <li>Find order via OrderRepository.findById(orderId)
     *   <li>Throw ResponseStatusException(NOT_FOUND) if order not found
     *   <li>Fetch order.customer relationship (lazy loading)
     *   <li>Fetch order.items relationships (lazy loading of OrderItem.product)
     *   <li>Build OrderDetailsResponse with all nested data
     * </ol>
     * 
     * <p><strong>Performance Considerations:</strong>
     * This is a read-only operation optimized with {@code @Transactional(readOnly = true)}:
     * - Disables unnecessary flush mode and change tracking
     * - Allows database optimizer to use read-only execution plans
     * - Improves concurrent read throughput
     * - Suitable for high-volume retrieval scenarios
     * 
     * <p><strong>Lazy Loading:</strong>
     * The order and its items are loaded within a transaction to prevent LazyInitializationException.
     * Product details for each item are accessed while the transaction is active.
     * Historical unit prices are retrieved from the OrderItem entity.
     * 
     * @param orderId the unique identifier of the order to retrieve
     * 
     * @return OrderDetailsResponse with complete order information including:
     *         - Basic order data (id, customerId, status, totalAmount, timestamps)
     *         - Customer information (ID, name, email, phone)
     *         - Complete list of OrderItemDetailResponse with product and historical pricing
     * 
     * @throws EntityNotFoundException (via ResponseStatusException) if order not found
     * 
     * @see Requirements 2.1-2.6, 4.1, 4.2 (read-only transaction)
     */
    @Transactional(readOnly = true)
    public OrderDetailsResponse getOrderDetails(Long orderId) {
        // Step 1 & 2: Find order and throw NOT_FOUND if not exists
        var order = orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Không tìm thấy đơn hàng ID: " + orderId
                ));

        // Step 3: Access customer (triggers lazy loading while in transaction context)
        var customer = order.getCustomer();

        // Step 4 & 5: Access items and build response with nested product data
        // All lazy loading happens within the @Transactional context
        List<OrderItemDetailResponse> itemResponses = order.getItems().stream()
                .map(item -> new OrderItemDetailResponse(
                        item.getId(),
                        item.getProduct().getId(),
                        item.getProduct().getName(),
                        item.getQuantity(),
                        item.getUnitPrice(),
                        item.getCreatedAt()
                ))
                .toList();

        // Build customer response
        CustomerResponse customerResponse = new CustomerResponse(
                customer.getId(),
                customer.getName(),
                customer.getEmail(),
                customer.getPhone()
        );

        // Build complete order details response
        return new OrderDetailsResponse(
                order.getId(),
                customer.getId(),
                order.getStatus().toString(),
                order.getTotalAmount(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                itemResponses,
                customerResponse
        );
    }

    /**
     * Updates the status of an order with full validation and state machine enforcement.
     * 
     * This method implements the complete order status update workflow with:
     * - Order existence validation
     * - New status format validation
     * - Self-transition prevention
     * - State machine transition validation
     * - Stock restoration on cancellation
     * 
     * <p><strong>Algorithm:</strong>
     * <ol>
     *   <li>Find order via OrderRepository.findById(orderId)
     *   <li>Throw ResponseStatusException(NOT_FOUND) if not found
     *   <li>Validate new status is valid OrderStatus enum value
     *   <li>Throw ResponseStatusException(BAD_REQUEST) if invalid status
     *   <li>Reject self-transitions (new status = current status)
     *   <li>Validate state machine transition from current to new status
     *   <li>Throw ResponseStatusException(BAD_REQUEST) for invalid transitions
     *   <li>Restore stock if transitioning to CANCELLED from PENDING or CONFIRMED
     *   <li>Update order.status and order.updatedAt
     *   <li>Persist changes via orderRepository.save()
     *   <li>Return OrderResponse with updated status and timestamp
     * </ol>
     * 
     * <p><strong>Valid State Transitions:</strong>
     * - PENDING: allow to CONFIRMED, CANCELLED
     * - CONFIRMED: allow to SHIPPED, CANCELLED
     * - SHIPPED: allow only to DELIVERED
     * - DELIVERED: reject all transitions (terminal state)
     * - CANCELLED: reject all transitions (terminal state)
     * 
     * <p><strong>Stock Restoration on Cancellation:</strong>
     * When transitioning to CANCELLED from PENDING or CONFIRMED:
     * - For each OrderItem, restore product.stockQuantity by adding quantity
     * - This reverses the stock deduction that occurred during order creation
     * - Ensures stock conservation across the order lifecycle
     * - Atomically persisted within the transaction
     * 
     * <p><strong>Transaction Management:</strong>
     * Uses {@code @Transactional} with rollbackFor = Exception.class to ensure atomicity:
     * - If validation fails, entire transaction is rolled back
     * - If stock restoration fails, entire transaction is rolled back
     * - Either all changes persist or none do
     * 
     * @param orderId the unique identifier of the order to update
     * @param newStatusStr the new status value as a string (e.g., "CONFIRMED", "CANCELLED")
     * 
     * @return OrderResponse with updated status and timestamp
     * 
     * @throws EntityNotFoundException if order not found
     * @throws IllegalArgumentException if status string is not a valid OrderStatus enum value
     * @throws IllegalStateException if status transition is invalid or self-transition attempted
     * 
     * @see Requirements 3.1-3.16, 5.1-5.4
     */
    @Transactional(rollbackFor = Exception.class)
    public OrderResponse updateOrderStatus(Long orderId, String newStatusStr) {
        // Step 1 & 2: Find order and throw NOT_FOUND if not exists
        var order = orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Không tìm thấy đơn hàng ID: " + orderId
                ));

        // Step 3 & 4: Validate new status is valid OrderStatus enum value
        OrderStatus newStatus;
        try {
            newStatus = OrderStatus.valueOf(newStatusStr.toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Trạng thái không hợp lệ: " + newStatusStr,
                    ex
            );
        }

        OrderStatus currentStatus = order.getStatus();

        // Step 5: Reject self-transitions (new status = current status)
        if (newStatus == currentStatus) {
            throw new IllegalStateException(
                    "Trạng thái mới phải khác trạng thái hiện tại"
            );
        }

        // Step 6 & 7: Validate state machine transition from current to new status
        // Check if transition is valid based on current status
        boolean isValidTransition = isValidStatusTransition(currentStatus, newStatus);
        if (!isValidTransition) {
            throw new IllegalStateException(
                    String.format(
                            "Không thể chuyển từ %s thành %s",
                            currentStatus.toString(),
                            newStatus.toString()
                    )
            );
        }

        // Step 8: Restore stock if transitioning to CANCELLED from PENDING or CONFIRMED
        if (newStatus == OrderStatus.CANCELLED && 
            (currentStatus == OrderStatus.PENDING || currentStatus == OrderStatus.CONFIRMED)) {
            
            // For each OrderItem, restore product.stockQuantity by adding quantity
            for (OrderItem item : order.getItems()) {
                Product product = item.getProduct();
                // Restore stock: add back the quantity that was deducted during order creation
                product.setStockQuantity(product.getStockQuantity() + item.getQuantity());
            }
        }

        // Step 9 & 10: Update order status and timestamp (PreUpdate callback sets timestamp)
        order.setStatus(newStatus);
        orderRepository.save(order);

        // Step 11: Return OrderResponse with updated status and timestamp
        return new OrderResponse(
                order.getId(),
                order.getCustomer().getId(),
                order.getStatus().toString(),
                order.getTotalAmount(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }

    /**
     * Validates whether a status transition is allowed by the state machine.
     * 
     * <p><strong>Valid transitions:</strong>
     * - PENDING: allow to CONFIRMED, CANCELLED
     * - CONFIRMED: allow to SHIPPED, CANCELLED
     * - SHIPPED: allow only to DELIVERED
     * - DELIVERED: reject all transitions (terminal state)
     * - CANCELLED: reject all transitions (terminal state)
     * 
     * @param currentStatus the current status
     * @param newStatus the desired new status
     * 
     * @return true if transition is valid, false otherwise
     */
    private boolean isValidStatusTransition(OrderStatus currentStatus, OrderStatus newStatus) {
        return switch (currentStatus) {
            // PENDING: can transition to CONFIRMED or CANCELLED
            case PENDING -> newStatus == OrderStatus.CONFIRMED || newStatus == OrderStatus.CANCELLED;
            
            // CONFIRMED: can transition to SHIPPED or CANCELLED
            case CONFIRMED -> newStatus == OrderStatus.SHIPPED || newStatus == OrderStatus.CANCELLED;
            
            // SHIPPED: can only transition to DELIVERED
            case SHIPPED -> newStatus == OrderStatus.DELIVERED;
            
            // Terminal states: reject all transitions
            case DELIVERED, CANCELLED -> false;
        };
    }
}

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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Transactional service for order creation with atomicity guarantees.
 * 
 * This service encapsulates all transactional logic for order creation, ensuring:
 * - Customer and product validation
 * - Pessimistic locking on products to prevent deadlocks
 * - Atomic stock deduction for all products
 * - Unit price capture at order creation time
 * - Idempotency key enforcement via database UNIQUE constraint
 * 
 * This service is separated from OrderService to maintain a clear transactional boundary
 * and facilitate exception handling (catching DataIntegrityViolationException for race conditions).
 * 
 * <p><strong>Validates:</strong> Requirements 1.1, 1.2, 1.5, 1.6, 1.7, 1.8, 1.9, 2.3, 3.1, 3.2, 3.3
 * 
 * @see OrderService
 * @see Requirements 3.1-3.6 for concurrency details
 */
@Service
@RequiredArgsConstructor
public class OrderTransactionalService {

    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;

    /**
     * Creates a new order with atomicity guarantees and pessimistic locking.
     * 
     * <p><strong>Algorithm:</strong>
     * <ol>
     *   <li>Validate customer exists via CustomerRepository.findById()
     *   <li>Aggregate quantities by productId (handle duplicate productIds from client input)
     *   <li>Acquire pessimistic locks via ProductRepository.findAllByIdInForUpdate(sortedProductIds)
     *       in ascending productId order to prevent deadlocks
     *   <li>Validate stock availability for all products
     *   <li>Deduct stock atomically for all products
     *   <li>Capture current product.price as unitPrice for each OrderItem
     *   <li>Calculate totalAmount = SUM(unitPrice × quantity)
     *   <li>Create Order with idempotencyKey, status=PENDING, timestamps
     *   <li>Create OrderItem entities for each item
     *   <li>Call orderRepository.saveAndFlush() to force immediate INSERT
     *       (triggers UNIQUE constraint violation on duplicate idempotency_key)
     * </ol>
     * 
     * <p><strong>Atomicity:</strong>
     * All changes in this method execute within a single database transaction.
     * If any exception occurs, the entire transaction is rolled back (rollbackFor = Exception.class).
     * Stock deductions, order creation, and item insertion either all succeed or all fail.
     * 
     * <p><strong>Concurrency Control:</strong>
     * Pessimistic locks are acquired on all product records in ascending productId order.
     * This prevents:
     * - Deadlocks (ascending order prevents circular waits)
     * - Race conditions (locks held until transaction completes)
     * - Overselling (stock checked and deducted atomically under locks)
     * 
     * <p><strong>Idempotency:</strong>
     * The database UNIQUE constraint on idempotency_key ensures that if this method is called
     * twice with the same idempotency key (before OrderService catches the exception),
     * the second insert will fail with DataIntegrityViolationException.
     * This exception is NOT caught here - it bubbles up to OrderService for handling.
     * 
     * @param request CreateOrderRequest containing customerId and items list
     * @param idempotencyKey the unique idempotency key (max 64 chars) from client request header
     * 
     * @return the newly created Order entity with all items and stock deductions persisted
     * 
     * @throws EntityNotFoundException if customer is not found, or if any product is not found
     * @throws IllegalStateException if stock is insufficient for any product
     * @throws org.springframework.dao.DataIntegrityViolationException if idempotency_key is duplicate
     *         (not caught here - bubbles up to OrderService for race condition handling)
     * 
     * @see OrderService#createOrder for idempotency handling and exception catching
     * @see Requirements 1.1-1.9, 2.3, 3.1-3.3
     */
    @Transactional(rollbackFor = Exception.class)
    public Order createOrderInTransaction(CreateOrderRequest request, String idempotencyKey) {
        // Step 1: Validate customer exists
        Customer customer = customerRepository.findById(request.customerId())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Không tìm thấy khách hàng ID: " + request.customerId()
                ));

        // Step 2: Aggregate quantities by productId (handle duplicate productIds from client)
        // If client sends same productId multiple times, sum the quantities
        Map<Long, Integer> quantityByProductId = new LinkedHashMap<>();
        for (CreateOrderItemRequest itemReq : request.items()) {
            quantityByProductId.merge(itemReq.productId(), itemReq.quantity(), Integer::sum);
        }

        // Step 3: Acquire pessimistic locks in ascending productId order (deadlock prevention)
        // This prevents deadlocks in concurrent scenarios by ensuring consistent lock ordering
        List<Long> sortedProductIds = quantityByProductId.keySet().stream()
                .sorted()
                .toList();

        List<Product> lockedProducts = productRepository.findAllByIdInForUpdate(sortedProductIds);

        // Verify all products were found (findAllByIdInForUpdate returns only found products)
        if (lockedProducts.size() != sortedProductIds.size()) {
            // Find which product is missing for better error message
            Map<Long, Product> foundProducts = lockedProducts.stream()
                    .collect(Collectors.toMap(Product::getId, p -> p));
            for (Long productId : sortedProductIds) {
                if (!foundProducts.containsKey(productId)) {
                    throw new EntityNotFoundException(
                            "Không tìm thấy sản phẩm ID: " + productId
                    );
                }
            }
        }

        // Step 4 & 5: Validate stock and calculate total amount
        // Build product map for efficient lookup
        Map<Long, Product> productMap = lockedProducts.stream()
                .collect(Collectors.toMap(Product::getId, p -> p));

        BigDecimal totalAmount = BigDecimal.ZERO;

        // First pass: validate ALL stocks before deducting ANY
        // This implements the fail-fast pattern - if any product has insufficient stock,
        // we throw exception immediately without modifying any product
        for (Map.Entry<Long, Integer> entry : quantityByProductId.entrySet()) {
            Long productId = entry.getKey();
            Integer requestedQty = entry.getValue();
            Product product = productMap.get(productId);

            if (product.getStockQuantity() < requestedQty) {
                throw new IllegalStateException(
                        String.format(
                                "Không đủ tồn kho cho sản phẩm '%s' (ID: %d). Yêu cầu: %d, Có sẵn: %d",
                                product.getName(),
                                product.getId(),
                                requestedQty,
                                product.getStockQuantity()
                        )
                );
            }
        }

        // Step 6, 7, 8: Create Order and OrderItems with captured unit prices
        Order order = Order.builder()
                .customer(customer)
                .idempotencyKey(idempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.ZERO) // Will be calculated below
                .build();

        // Second pass: deduct stock and create order items
        // Now that all validations passed, we proceed with atomic stock deduction
        for (Map.Entry<Long, Integer> entry : quantityByProductId.entrySet()) {
            Long productId = entry.getKey();
            Integer requestedQty = entry.getValue();
            Product product = productMap.get(productId);

            // Deduct stock (held within transaction lock - persisted with order)
            product.setStockQuantity(product.getStockQuantity() - requestedQty);

            // Capture current price as unit price (historical price at order creation time),
            // normalized once to currency scale 2 so that line items and order total reconcile exactly.
            BigDecimal capturedUnitPrice = product.getPrice().setScale(2, RoundingMode.HALF_UP);

            // Create order item with captured unit price and quantity
            OrderItem orderItem = OrderItem.builder()
                    .product(product)
                    .quantity(requestedQty)
                    .unitPrice(capturedUnitPrice)
                    .build();

            // Add item to order (bidirectional relationship will be set by order)
            order.getItems().add(orderItem);
            orderItem.setOrder(order);

            // Calculate total amount: SUM(unitPrice × quantity)
            // Intermediate accumulation stays exact (BigDecimal multiply/add never lose precision).
            totalAmount = totalAmount.add(capturedUnitPrice.multiply(BigDecimal.valueOf(requestedQty)));
        }

        // Set calculated total amount on order.
        // Single rounding at the final boundary: total equals the exact sum of the persisted
        // line amounts, so SUM(OrderItem.unitPrice × quantity) == Order.totalAmount.
        order.setTotalAmount(totalAmount.setScale(2, RoundingMode.HALF_UP));

        // Step 9 & 10: Persist order with saveAndFlush to force immediate INSERT
        // saveAndFlush() forces immediate database INSERT instead of lazy flush at transaction end.
        // This triggers the database UNIQUE constraint on idempotency_key immediately,
        // allowing DataIntegrityViolationException to be caught by OrderService.
        return orderRepository.saveAndFlush(order);
    }
}

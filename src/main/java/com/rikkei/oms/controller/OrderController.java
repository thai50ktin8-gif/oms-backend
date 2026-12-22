package com.rikkei.oms.controller;

import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.dto.OrderDetailsResponse;
import com.rikkei.oms.dto.OrderResponse;
import com.rikkei.oms.dto.UpdateOrderStatusRequest;
import com.rikkei.oms.service.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

/**
 * REST controller for order management endpoints.
 * 
 * This controller handles HTTP requests related to order operations including:
 * - Creating new orders with idempotency support
 * - Retrieving order details
 * - Updating order status through the lifecycle
 * 
 * <p><strong>Idempotency Support:</strong>
 * The POST /api/v1/orders endpoint requires an Idempotency-Key header to ensure
 * idempotent order creation. Duplicate requests with the same Idempotency-Key
 * will return the original order response without creating duplicates or
 * deducting stock multiple times.
 * 
 * @see OrderService for business logic and idempotency handling
 * @see Requirements 2.1, 2.2 for idempotency header specification
 */
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    /**
     * Creates a new order with idempotency support.
     * 
     * <p><strong>Endpoint:</strong> POST /api/v1/orders
     * 
     * <p><strong>Request:</strong>
     * - Header: Idempotency-Key (required, non-blank, max 64 characters)
     * - Body: CreateOrderRequest (customerId and items list)
     * 
     * <p><strong>Response:</strong>
     * - Status: 201 Created
     * - Location header: URI to the newly created order (/api/v1/orders/{id})
     * - Body: OrderResponse with order details
     * 
     * <p><strong>Idempotency Behavior:</strong>
     * - If the same Idempotency-Key is provided multiple times, the same order
     *   response is returned each time without creating duplicates
     * - Stock is deducted exactly once, even with duplicate requests
     * - Clients can safely retry requests without worrying about duplicate orders
     * 
     * <p><strong>Validation:</strong>
     * - Idempotency-Key must be non-blank (NotBlank constraint)
     * - Idempotency-Key must not exceed 64 characters (Size constraint)
     * - CreateOrderRequest is validated including customerId presence and items validation
     * 
     * @param idempotencyKey the unique idempotency key from request header
     *                       (non-blank, max 64 characters)
     * @param request the order creation request containing customerId and items
     * 
     * @return ResponseEntity with 201 Created status, Location header, and OrderResponse body
     * 
     * @throws EntityNotFoundException if customer not found or if any product not found
     * @throws IllegalStateException if stock insufficient for any product
     * 
     * @see Requirements 2.1 (Idempotency-Key Header Requirement)
     * @see Requirements 2.2 (Idempotency-Key Validation Format)
     * @see OrderService#createOrder for complete order creation logic
     */
    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader("Idempotency-Key")
            @NotBlank(message = "Idempotency-Key không được để trống")
            @Size(max = 64, message = "Idempotency-Key không được vượt quá 64 ký tự")
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {

        // Delegate to service for order creation with idempotency handling
        OrderResponse orderResponse = orderService.createOrder(request, idempotencyKey);

        // Build Location header URI pointing to the new order resource
        // e.g., /api/v1/orders/123
        URI locationUri = ServletUriComponentsBuilder
                .fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(orderResponse.id())
                .toUri();

        // Return 201 Created with Location header and order response body
        return ResponseEntity.created(locationUri).body(orderResponse);
    }

    /**
     * Retrieves comprehensive details of a specific order.
     * 
     * <p><strong>Endpoint:</strong> GET /api/v1/orders/{id}
     * 
     * <p><strong>Request:</strong>
     * - Path Parameter: id (order ID)
     * 
     * <p><strong>Response:</strong>
     * - Status: 200 OK
     * - Body: OrderDetailsResponse with complete order information including:
     *   - Order details (id, customerId, status, totalAmount, timestamps)
     *   - Customer information (ID, name, email, phone)
     *   - Complete list of items with product details and historical pricing
     * 
     * <p><strong>Performance:</strong>
     * Uses read-only transaction for optimization:
     * - Disables unnecessary flush mode
     * - Allows database to use read-only execution plans
     * - Improves concurrent read throughput
     * 
     * @param id the order ID to retrieve
     * 
     * @return ResponseEntity with 200 OK status and OrderDetailsResponse body
     * 
     * @throws EntityNotFoundException if order not found (returns 404)
     * 
     * @see Requirements 2.1-2.6, 4.1, 4.2
     */
    @GetMapping("/{id}")
    public ResponseEntity<OrderDetailsResponse> getOrderDetails(@PathVariable Long id) {
        // Delegate to service for order detail retrieval
        OrderDetailsResponse orderDetails = orderService.getOrderDetails(id);

        // Return 200 OK with order details response body
        return ResponseEntity.ok(orderDetails);
    }

    /**
     * Updates the status of an existing order.
     * 
     * <p><strong>Endpoint:</strong> PUT /api/v1/orders/{id}/status
     * 
     * <p><strong>Request:</strong>
     * - Path Parameter: id (order ID)
     * - Body: UpdateOrderStatusRequest (new status value)
     * 
     * <p><strong>Response:</strong>
     * - Status: 200 OK
     * - Body: OrderResponse with updated order details
     * 
     * <p><strong>Status Transitions:</strong>
     * Valid transitions are enforced by the state machine:
     * - PENDING → CONFIRMED, CANCELLED
     * - CONFIRMED → SHIPPED, CANCELLED
     * - SHIPPED → DELIVERED
     * - DELIVERED → (no transitions allowed, terminal state)
     * - CANCELLED → (no transitions allowed, terminal state)
     * 
     * <p><strong>Stock Restoration on Cancellation:</strong>
     * When transitioning to CANCELLED from PENDING or CONFIRMED:
     * - For each OrderItem, restore product.stockQuantity by adding quantity
     * - Restoration is atomic within the transaction
     * - Ensures stock conservation and proper reversibility
     * 
     * @param id the order ID to update
     * @param request the update status request with new status value
     * 
     * @return ResponseEntity with 200 OK status and updated OrderResponse body
     * 
     * @throws EntityNotFoundException if order not found (returns 404)
     * @throws IllegalArgumentException if status value is invalid (returns 400)
     * @throws IllegalStateException if status transition is invalid (returns 400)
     * 
     * @see Requirements 3.1-3.16, 5.1-5.4
     */
    @PutMapping("/{id}/status")
    public ResponseEntity<OrderResponse> updateOrderStatus(
            @PathVariable Long id,
            @Valid @RequestBody UpdateOrderStatusRequest request) {

        // Delegate to service for status update with validation and state machine
        OrderResponse updatedOrder = orderService.updateOrderStatus(id, request.status());

        // Return 200 OK with updated order response body
        return ResponseEntity.ok(updatedOrder);
    }
}

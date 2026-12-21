# Implementation Plan: Order Management Feature

## Overview

This implementation plan provides a detailed breakdown of the Order Management feature into 7 waves of development work. The feature spans three core operations (Create Order, Get Order Details, Update Order Status) and includes complete data persistence, business logic, REST API endpoints, testing, and documentation.

**Total Tasks**: 48 implementation tasks organized into 7 waves with clear dependencies.

## Tasks

### Wave 0: Setup & Data Persistence

- [x] 0.1 Create Order JPA entity with customer relationship and status enum
  - _Requirements: 1.5, 1.6, 2.2, 3.15_
  - Add `id`, `customer`, `status`, `totalAmount`, `createdAt`, `updatedAt` fields
  - Implement `@PrePersist` and `@PreUpdate` lifecycle callbacks
  - Add database table migration for `orders` table

- [x] 0.2 Create OrderItem JPA entity with product reference and historical price
  - _Requirements: 1.6, 1.7, 2.4_
  - Add `id`, `order`, `product`, `quantity`, `unitPrice`, `createdAt` fields
  - Implement cascade delete relationship with Order
  - Add database table migration for `order_items` table with foreign key indices

- [x] 0.3 Create OrderStatus enum with five states (PENDING, CONFIRMED, SHIPPED, DELIVERED, CANCELLED)
  - _Requirements: 1.5, 3.2, 3.3, 3.4, 3.5, 3.6_
  - Define enum values in proper order for state machine logic

- [x] 0.4 Create OrderRepository extending JpaRepository
  - _Requirements: 2.1, 3.1_
  - Add query methods: `findByCustomer()`, `findByStatus()`

- [x] 0.5 Create database schema migration (Flyway or Liquibase)
  - _Requirements: 1.5, 2.1, 3.1_
  - Create `orders` and `order_items` tables with proper constraints
  - Add indices on `customer_id`, `status`, `order_id`
  - Create foreign key relationships and cascade rules

---

### Wave 1: DTOs & Domain Exceptions

- [ ] 1.1 Create CreateOrderItemRequest and CreateOrderRequest record classes
  - _Requirements: 1.1, 1.2, 1.10, 1.11, 1.12_
  - Add Jakarta validation annotations for null checks and input validation
  - Support serialization/deserialization from JSON

- [ ] 1.2 Create OrderResponse and OrderDetailsResponse record classes
  - _Requirements: 2.3, 2.4, 2.5, 3.15_
  - Include nested OrderItemDetailResponse for order items
  - Ensure immutability with Java records

- [ ] 1.3 Create UpdateOrderStatusRequest record class
  - _Requirements: 3.1, 3.13_
  - Add validation for status value

- [ ] 1.4 Create Jakarta Validation annotations on request DTOs
  - _Requirements: 1.1, 1.2, 1.10, 1.11, 1.12, 3.1, 3.13_
  - Add `@NotNull`, `@NotEmpty`, `@Valid`, `@Min(1)`, `@NotBlank` annotations to record classes
  - On `CreateOrderRequest`: `@NotNull` on customerId, `@NotEmpty @Valid` on items list
  - On `CreateOrderItemRequest`: `@NotNull` on productId, `@NotNull @Min(1)` on quantity
  - On `UpdateOrderStatusRequest`: `@NotBlank` on status
  - Ensure `@Valid` in OrderController will trigger nested validation

- [ ] 1.5 Enhance GlobalExceptionHandler with ResponseStatusException mapping
  - _Requirements: 1.1, 1.2, 1.3, 1.11, 1.12, 2.1, 3.1, 3.7, 3.8, 3.9, 3.10_
  - Verify existing handler catches ResponseStatusException
  - Return ErrorResponse record with status, message, and timestamp
  - Return validation errors map with field-level error messages

---

### Wave 2: Order Creation (Create Order)

- [ ] 2.1 Implement createOrder service method - customer and product validation
  - _Requirements: 1.1, 1.2_
  - Validate customerId exists via CustomerRepository.findById()
  - Throw ResponseStatusException(NOT_FOUND, "Không tìm thấy khách hàng ID: ...") if not found
  - Validate all productIds exist via ProductRepository.findById()
  - Throw ResponseStatusException(NOT_FOUND, "Không tìm thấy sản phẩm ID: ...") if any missing

- [ ] 2.2 Implement createOrder service method - duplicate productId check
  - _Requirements: 1.12_
  - Check for duplicate productIds in items list
  - Throw ResponseStatusException(BAD_REQUEST, "Mã sản phẩm bị trùng lặp...")

- [ ] 2.3 Implement createOrder service method - input validation via annotations
  - _Requirements: 1.10, 1.11, 1.13_
  - Rely on Jakarta validation annotations on CreateOrderRequest record
  - Additional programmatic checks for business rules beyond annotation scope
  - ValidationExceptions automatically handled by GlobalExceptionHandler

- [ ] 2.4 Implement createOrder service method - stock availability check
  - _Requirements: 1.3, 1.4_
  - Check product.stockQuantity for each item against requested quantity
  - Throw ResponseStatusException(CONFLICT, "Không đủ tồn kho cho sản phẩm ID ... Yêu cầu: X, Có sẵn: Y")

- [ ] 2.5 Implement createOrder service method - order creation with atomicity
  - _Requirements: 1.5, 1.6, 1.7, 1.8, 1.9_
  - Capture current product.price as unitPrice for each item
  - Calculate totalAmount = SUM(unitPrice × quantity) for all items
  - Create Order entity with PENDING status and timestamps
  - Create OrderItem entities for each item
  - Atomically deduct stock from all products (product.stockQuantity -= quantity)
  - Annotate with @Transactional to ensure atomicity and rollback on exception
  - Return OrderResponse

- [ ] 2.6 Write unit tests for createOrder
  - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.9, 1.10, 1.11, 1.12, 1.13_
  - Test successful order creation with single and multiple items
  - Test customer not found → ResponseStatusException(NOT_FOUND)
  - Test product not found → ResponseStatusException(NOT_FOUND)
  - Test insufficient stock for single/multiple products → ResponseStatusException(CONFLICT)
  - Test duplicate productId rejection → ResponseStatusException(BAD_REQUEST)
  - Test empty items list rejection (via validation annotations)
  - Test invalid quantity rejection (via validation annotations)
  - Test null field rejection (via validation annotations)
  - Test unit price capture and total amount calculation accuracy
  - Test stock deduction is correct for each product

- [ ] 2.7 Write integration tests for createOrder
  - _Requirements: 1.1-1.13_
  - Test full flow with database persistence and stock updates
  - Test transaction rollback on validation failure (verify stock not deducted if error occurs)
  - Test concurrent order creation on limited stock (verify atomicity)
  - Verify stock deductions persist correctly in database
  - Verify OrderItems store historical prices from order time, not current prices

---

### Wave 3: Order Retrieval (Get Order Details)

- [ ] 3.1 Implement getOrderDetails service method
  - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - Find order via OrderRepository.findById()
  - Throw ResponseStatusException(NOT_FOUND, "Không tìm thấy đơn hàng ID: ...") if not found
  - Fetch order.customer relationship
  - Fetch order.items relationships (handle LAZY loading of OrderItem.product)
  - For each item, retrieve product details and historical unitPrice
  - Calculate and verify totalAmount matches stored value
  - Build OrderDetailsResponse with all nested data

- [ ] 3.2 Annotate getOrderDetails with `@Transactional(readOnly = true)`
  - _Requirements: 2.6_
  - Optimize read-only operation

- [ ] 3.3 Write unit tests for getOrderDetails
  - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - Test successful retrieval with single item
  - Test successful retrieval with multiple items
  - Test order not found
  - Test customer and product data correctness
  - Test historical prices (verify prices don't match current product prices after update)

- [ ] 3.4 Write integration tests for getOrderDetails
  - _Requirements: 2.1-2.6_
  - Test full retrieval flow from database
  - Test nested object structure and data completeness (customer, items, products)
  - Test concurrency scenarios (simultaneous order creation and retrieval)

---

### Wave 4: Order Status Management (Update Order Status)

- [ ] 4.1 Implement updateOrderStatus service method - validation
  - _Requirements: 3.1, 3.13, 3.14_
  - Find order via OrderRepository.findById()
  - Throw ResponseStatusException(NOT_FOUND, "Không tìm thấy đơn hàng ID: ...") if not found
  - Validate new status is valid OrderStatus enum value
  - Throw ResponseStatusException(BAD_REQUEST, "Trạng thái không hợp lệ: ...") if invalid
  - Reject self-transitions (new status = current status)
  - Throw ResponseStatusException(BAD_REQUEST, "Trạng thái mới phải khác trạng thái hiện tại")

- [ ] 4.2 Implement updateOrderStatus service method - transition validation
  - _Requirements: 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.11_
  - Validate transition from PENDING: allow to CONFIRMED, CANCELLED
  - Validate transition from CONFIRMED: allow to SHIPPED, CANCELLED
  - Validate transition from SHIPPED: allow only to DELIVERED
  - Validate transition from DELIVERED: reject all transitions (terminal state)
  - Validate transition from CANCELLED: reject all transitions (terminal state)
  - Throw ResponseStatusException(BAD_REQUEST, "Không thể chuyển từ X thành Y") for invalid transitions

- [ ] 4.3 Implement updateOrderStatus service method - stock restoration on cancellation
  - _Requirements: 3.11, 3.12_
  - When transitioning to CANCELLED from PENDING or CONFIRMED:
    - For each OrderItem, restore product.stockQuantity by adding quantity
    - Ensure atomicity with @Transactional

- [ ] 4.4 Implement updateOrderStatus service method - persistence and response
  - _Requirements: 3.15_
  - Update order.status to newStatus
  - Update order.updatedAt timestamp
  - Persist changes via orderRepository.save()
  - Return OrderResponse with updated status and timestamp

- [ ] 4.5 Write unit tests for updateOrderStatus
  - _Requirements: 3.1-3.16_
  - Test all 5 valid transitions (PENDING→CONFIRMED, PENDING→CANCELLED, CONFIRMED→SHIPPED, CONFIRMED→CANCELLED, SHIPPED→DELIVERED)
  - Test all invalid transitions with ResponseStatusException(BAD_REQUEST)
  - Test terminal state prevention (DELIVERED and CANCELLED reject all further transitions)
  - Test self-transition rejection → ResponseStatusException(BAD_REQUEST)
  - Test invalid status value rejection (via validation annotations)
  - Test stock restoration on cancellation (verify product.stockQuantity increases)
  - Test order not found → ResponseStatusException(NOT_FOUND)
  - Test cancellation allowed from PENDING and CONFIRMED
  - Test cancellation prevented from SHIPPED and DELIVERED

- [ ] 4.6 Write integration tests for updateOrderStatus
  - _Requirements: 3.1-3.16_
  - Test full status lifecycle (PENDING → CONFIRMED → SHIPPED → DELIVERED)
  - Test cancellation flow with stock restoration (verify stockQuantity increases)
  - Test transaction rollback on failure (verify status not changed if error occurs)
  - Test concurrent status updates on same order (ensure atomicity)
  - Verify stock is properly restored after cancellation by comparing before/after values

---

### Wave 5: REST API Controllers

- [ ] 5.1 Create OrderController class with constructor injection
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Use `@RequiredArgsConstructor` (Lombok) for dependency injection
  - Inject OrderService dependency

- [ ] 5.2 Implement POST /api/v1/orders endpoint
  - _Requirements: 1.1-1.13_
  - Accept `@Valid CreateOrderRequest` body
  - Call orderService.createOrder()
  - Return ResponseEntity with 201 Created status
  - Include Location header with new order URI

- [ ] 5.3 Implement GET /api/v1/orders/{id} endpoint
  - _Requirements: 2.1-2.6_
  - Accept pathVariable `id`
  - Call orderService.getOrderDetails()
  - Return ResponseEntity with 200 OK status

- [ ] 5.4 Implement PUT /api/v1/orders/{id}/status endpoint
  - _Requirements: 3.1-3.16_
  - Accept pathVariable `id` and `@Valid UpdateOrderStatusRequest` body
  - Call orderService.updateOrderStatus()
  - Return ResponseEntity with 200 OK status

- [ ] 5.5 Write integration tests for OrderController
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Test HTTP status codes for success cases
  - Test HTTP status codes for error cases (400, 404, 409)
  - Test request/response serialization
  - Test all three endpoints with realistic payloads

---

### Wave 6: Documentation & Compliance

- [ ] 6.1 Add JavaDoc comments to Order and OrderItem entities
  - _Requirements: All_
  - Document purpose, fields, and relationships
  - Include references to related business logic

- [ ] 6.2 Add JavaDoc comments to OrderService class
  - _Requirements: All_
  - Document each method: parameters, return value, exceptions
  - Include requirement traceability

- [ ] 6.3 Add JavaDoc comments to OrderController class
  - _Requirements: All_
  - Document each endpoint: HTTP method, path, parameters, responses
  - Include business meaning

- [ ] 6.4 Add inline comments to complex business logic
  - _Requirements: 1.8, 1.9, 3.11, 3.12_
  - Explain transaction atomicity guarantees
  - Explain stock deduction and restoration logic

- [ ] 6.5 Verify compliance with project steering rules
  - _Steering: coding-standards.md, structure.md, api-design.md_
  - Confirm 3-tier architecture (Controller → Service → Repository)
  - Verify no JPA entities exposed in API responses
  - Confirm constructor injection via Lombok
  - Verify error handling via @RestControllerAdvice
  - Confirm read/write transaction annotations applied

---

### Wave 7: Acceptance Testing & Handoff

- [ ] 7.1 Run all unit and integration tests with coverage report
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Verify all tests pass
  - Achieve >80% code coverage for service and controller

- [ ] 7.2 Perform manual API testing with realistic scenarios
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Create order with valid data
  - Retrieve order details
  - Update order through status lifecycle
  - Cancel order and verify stock restoration
  - Trigger each validation error scenario

- [ ] 7.3 Verify correctness properties
  - _Design: Correctness Properties_
  - Verify atomicity property with transaction failure simulation
  - Verify price immutability by comparing stored vs current prices
  - Verify total amount accuracy across multiple orders
  - Verify stock conservation (deductions = restorations)
  - Verify status transition validity
  - Verify timestamp ordering

- [ ] 7.4 Load testing and performance validation
  - _Design: Deployment Considerations_
  - Test concurrent order creation on limited stock
  - Verify database connection pooling
  - Monitor transaction throughput

- [ ] 7.5 Database migration verification
  - _Requirements: 0.1-0.5_
  - Apply migrations to development database
  - Verify schema creation
  - Verify indices are created
  - Verify foreign key constraints work

---

## Task Dependency Graph

```json
{
  "waves": [
    {
      "id": 0,
      "tasks": ["0.1", "0.2", "0.3", "0.4", "0.5"]
    },
    {
      "id": 1,
      "tasks": ["1.1", "1.2", "1.3", "1.4", "1.5"]
    },
    {
      "id": 2,
      "tasks": ["2.1", "2.2", "2.3", "2.4", "2.5", "2.6", "2.7"]
    },
    {
      "id": 3,
      "tasks": ["3.1", "3.2", "3.3", "3.4"]
    },
    {
      "id": 4,
      "tasks": ["4.1", "4.2", "4.3", "4.4", "4.5", "4.6"]
    },
    {
      "id": 5,
      "tasks": ["5.1", "5.2", "5.3", "5.4", "5.5"]
    },
    {
      "id": 6,
      "tasks": ["6.1", "6.2", "6.3", "6.4", "6.5"]
    },
    {
      "id": 7,
      "tasks": ["7.1", "7.2", "7.3", "7.4", "7.5"]
    }
  ]
}
```

**Wave Flow Explanation**:
- **Wave 0**: Data model setup (entities, enums, repositories) - foundation for all other waves
- **Wave 1**: DTOs and exception classes - required by all service implementations
- **Wave 2**: Create Order feature - independent of retrieval/status updates
- **Wave 3**: Get Order Details feature - depends on Order entities from Wave 0
- **Wave 4**: Update Order Status feature - depends on Order entities and Create Order atomicity patterns
- **Wave 5**: REST API controllers - depends on all service implementations (Waves 2-4)
- **Wave 6**: Documentation - can proceed in parallel with testing but after code is written
- **Wave 7**: Testing and verification - final acceptance testing depends on all implementation tasks

## Notes

**Implementation Order**: Follow wave sequence strictly to maintain dependency integrity. Each wave should complete before the next begins, except where noted as parallelizable.

**Testing Strategy**: Each feature wave (2, 3, 4) includes both unit and integration tests. Wave 7 performs comprehensive acceptance testing and verification.

**Code Quality**: All code must adhere to the project's steering rules (coding-standards.md, structure.md, api-design.md) including 3-tier architecture, constructor injection, and centralized exception handling.

**Stock Management**: Atomic transactions are critical for data consistency. Use `@Transactional` annotation on all methods that modify stock (createOrder and updateOrderStatus when cancelling).

**Traceability**: Each task includes requirement mappings (e.g., _Requirements: 1.1, 1.2_) to enable verification that all acceptance criteria are addressed.


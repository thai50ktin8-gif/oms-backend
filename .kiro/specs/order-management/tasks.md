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

- [x] 1.1 Create CreateOrderItemRequest and CreateOrderRequest record classes
  - _Requirements: 1.1, 1.2, 1.10, 1.11, 1.12_
  - Add Jakarta validation annotations for null checks and input validation
  - Support serialization/deserialization from JSON

- [x] 1.2 Create OrderResponse and OrderDetailsResponse record classes
  - _Requirements: 2.3, 2.4, 2.5, 3.15_
  - Include nested OrderItemDetailResponse for order items
  - Ensure immutability with Java records

- [x] 1.3 Create UpdateOrderStatusRequest record class
  - _Requirements: 3.1, 3.13_
  - Add validation for status value

- [x] 1.4 Create Jakarta Validation annotations on request DTOs
  - _Requirements: 1.1, 1.2, 1.10, 1.11, 1.12, 3.1, 3.13_
  - Add `@NotNull`, `@NotEmpty`, `@Valid`, `@Min(1)`, `@NotBlank` annotations to record classes
  - On `CreateOrderRequest`: `@NotNull` on customerId, `@NotEmpty @Valid` on items list
  - On `CreateOrderItemRequest`: `@NotNull` on productId, `@NotNull @Min(1)` on quantity
  - On `UpdateOrderStatusRequest`: `@NotBlank` on status
  - Ensure `@Valid` in OrderController will trigger nested validation

- [x] 1.5 Enhance GlobalExceptionHandler with ResponseStatusException mapping
  - _Requirements: 1.1, 1.2, 1.3, 1.11, 1.12, 2.1, 3.1, 3.7, 3.8, 3.9, 3.10_
  - Verify existing handler catches ResponseStatusException
  - Return ErrorResponse record with status, message, and timestamp
  - Return validation errors map with field-level error messages

---

### Wave 2: Flyway Migrations & Pessimistic Lock Support

- [x] 2.1 Create Flyway migration V3 for idempotency and stock constraints
  - _Requirements: 2.3, 2.6, 3.7, 6.1, 6.2, 6.3, 6.5_
  - Add `idempotency_key VARCHAR(64) UNIQUE NOT NULL` column to orders table
  - Add CHECK constraint `(stock_quantity >= 0)` on products.stock_quantity
  - Verify migration file location: `src/main/resources/db/migration/V3__add_idempotency_and_stock_constraints.sql`
  - Ensure UNIQUE index is created for fast idempotency_key lookups

- [x] 2.2 Add ProductRepository.findAllByIdInForUpdate() method with pessimistic locking
  - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6_
  - Implement `@Lock(LockModeType.PESSIMISTIC_WRITE)` annotation
  - Implement `@Query("SELECT p FROM Product p WHERE p.id IN :ids ORDER BY p.id ASC")` JPQL
  - Acquire exclusive locks in ascending productId order (deadlock prevention)
  - Use `@Param("ids") List<Long> ids` parameter binding

- [x] 2.3 Add OrderRepository.findByIdempotencyKey() method
  - _Requirements: 2.1, 2.3, 2.4, 2.5_
  - Implement `Optional<Order> findByIdempotencyKey(String idempotencyKey)`
  - Support fast lookup for duplicate key detection

- [x] 2.4 Add Order.idempotencyKey JPA field
  - _Requirements: 2.1, 2.3, 2.4, 2.5, 2.6_
  - Add `@Column(nullable = false, unique = true, length = 64)` annotation
  - Ensure column maps to database UNIQUE constraint from V3 migration

---

### Wave 3: Order Creation (Create Order with Idempotency & Locking)

- [x] 3.1 Implement OrderTransactionalService.createOrderInTransaction()
  - _Requirements: 1.1, 1.2, 1.5, 1.6, 1.7, 1.8, 1.9, 2.3, 3.1, 3.2, 3.3_
  - Validate customerId exists via CustomerRepository.findById()
  - Throw EntityNotFoundException if customer not found
  - Aggregate quantities by productId (handle duplicate productIds from client)
  - Acquire pessimistic locks via ProductRepository.findAllByIdInForUpdate(sortedProductIds)
  - Locks acquired in ascending productId order (deadlock prevention)
  - Validate stock availability for all products (product.stockQuantity >= requestedQty)
  - Throw IllegalStateException for insufficient stock
  - Deduct stock atomically for all products (product.stockQuantity -= quantity)
  - Capture current product.price as unitPrice for each OrderItem
  - Calculate totalAmount = SUM(unitPrice × quantity)
  - Create Order with idempotencyKey, status=PENDING, timestamps
  - Create OrderItem entities for each item
  - Call orderRepository.saveAndFlush() to force immediate INSERT (triggers UNIQUE constraint on duplicate key)
  - Annotate with `@Transactional(rollbackFor = Exception.class)` for atomicity
  - Throw DataIntegrityViolationException if idempotency_key is duplicate

- [x] 3.2 Implement OrderService.findExistingOrder()
  - _Requirements: 2.4, 2.5_
  - Query OrderRepository.findByIdempotencyKey(idempotencyKey)
  - Return Optional<OrderResponse> for fast-path duplicate detection
  - Annotate with `@Transactional(readOnly = true)`

- [x] 3.3 Implement OrderService.createOrder() with idempotency handling
  - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - Call findExistingOrder() first (fast-path: return cached order if exists)
  - Attempt createOrderInTransaction() from OrderTransactionalService
  - Catch DataIntegrityViolationException (race condition: duplicate key inserted)
  - Return findExistingOrder() result on duplicate key (idempotent behavior)
  - Throw EntityNotFoundException if order still not found (should not occur)
  - Delegate input validation and stock errors to OrderTransactionalService

- [x] 3.4 Implement OrderController.createOrder() with Idempotency-Key header
  - _Requirements: 2.1, 2.2_
  - Accept `@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey`
  - Pass idempotencyKey to orderService.createOrder()
  - Return ResponseEntity with 201 Created status
  - Include Location header with new order URI (optional but recommended)

- [x] 3.5 Write unit tests for createOrder with idempotency
  - _Requirements: 1.1-1.13, 2.1-2.6_
  - Test successful order creation with single and multiple items
  - Test customer not found → EntityNotFoundException
  - Test product not found → EntityNotFoundException
  - Test insufficient stock → IllegalStateException
  - Test duplicate productId aggregation (merge quantities)
  - Test empty items list rejection
  - Test invalid quantity rejection
  - Test null field rejection
  - Test unit price capture and total amount accuracy
  - Test stock deduction correctness
  - Test duplicate Idempotency-Key returns cached order (fast-path)
  - Test race condition handling (DataIntegrityViolationException caught)
  - Test idempotent retry does NOT deduct stock twice

- [x] 3.6 Write integration tests for createOrder with concurrent and idempotency scenarios
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.6_
  - Test full flow with database persistence and stock updates
  - Test transaction rollback on failure (verify stock not deducted if error occurs)
  - Test concurrent order creation on limited stock (verify atomicity with pessimistic locks)
  - Test concurrent requests with same Idempotency-Key (verify only one order created)
  - Test idempotent retry after success (return original order, no duplicate)
  - Test idempotent retry after partial failure (database constraint prevents duplicate)
  - Verify stock deductions persist correctly and atomically
  - Verify OrderItems store historical prices from order creation time
  - Verify Idempotency-Key is stored with order and is UNIQUE in database

---

### Wave 4: Order Retrieval (Get Order Details)

- [x] 4.1 Implement getOrderDetails service method
  - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - Find order via OrderRepository.findById()
  - Throw ResponseStatusException(NOT_FOUND, "Không tìm thấy đơn hàng ID: ...") if not found
  - Fetch order.customer relationship
  - Fetch order.items relationships (handle LAZY loading of OrderItem.product)
  - For each item, retrieve product details and historical unitPrice
  - Calculate and verify totalAmount matches stored value
  - Build OrderDetailsResponse with all nested data

- [x] 4.2 Annotate getOrderDetails with `@Transactional(readOnly = true)`
  - _Requirements: 2.6_
  - Optimize read-only operation

- [x] 4.3 Write unit tests for getOrderDetails
  - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - Test successful retrieval with single item
  - Test successful retrieval with multiple items
  - Test order not found
  - Test customer and product data correctness
  - Test historical prices (verify prices don't match current product prices after update)

- [x] 4.4 Write integration tests for getOrderDetails
  - _Requirements: 2.1-2.6_
  - Test full retrieval flow from database
  - Test nested object structure and data completeness (customer, items, products)
  - Test concurrency scenarios (simultaneous order creation and retrieval)

---

### Wave 5: Order Status Management (Update Order Status)

- [x] 5.1 Implement updateOrderStatus service method - validation
  - _Requirements: 3.1, 3.13, 3.14_
  - Find order via OrderRepository.findById()
  - Throw ResponseStatusException(NOT_FOUND, "Không tìm thấy đơn hàng ID: ...") if not found
  - Validate new status is valid OrderStatus enum value
  - Throw ResponseStatusException(BAD_REQUEST, "Trạng thái không hợp lệ: ...") if invalid
  - Reject self-transitions (new status = current status)
  - Throw ResponseStatusException(BAD_REQUEST, "Trạng thái mới phải khác trạng thái hiện tại")

- [x] 5.2 Implement updateOrderStatus service method - transition validation
  - _Requirements: 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.11_
  - Validate transition from PENDING: allow to CONFIRMED, CANCELLED
  - Validate transition from CONFIRMED: allow to SHIPPED, CANCELLED
  - Validate transition from SHIPPED: allow only to DELIVERED
  - Validate transition from DELIVERED: reject all transitions (terminal state)
  - Validate transition from CANCELLED: reject all transitions (terminal state)
  - Throw ResponseStatusException(BAD_REQUEST, "Không thể chuyển từ X thành Y") for invalid transitions

- [x] 5.3 Implement updateOrderStatus service method - stock restoration on cancellation
  - _Requirements: 3.11, 3.12_
  - When transitioning to CANCELLED from PENDING or CONFIRMED:
    - For each OrderItem, restore product.stockQuantity by adding quantity
    - Ensure atomicity with @Transactional

- [x] 5.4 Implement updateOrderStatus service method - persistence and response
  - _Requirements: 3.15_
  - Update order.status to newStatus
  - Update order.updatedAt timestamp
  - Persist changes via orderRepository.save()
  - Return OrderResponse with updated status and timestamp

- [x] 5.5 Write unit tests for updateOrderStatus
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

- [x] 5.6 Write integration tests for updateOrderStatus
  - _Requirements: 3.1-3.16_
  - Test full status lifecycle (PENDING → CONFIRMED → SHIPPED → DELIVERED)
  - Test cancellation flow with stock restoration (verify stockQuantity increases)
  - Test transaction rollback on failure (verify status not changed if error occurs)
  - Test concurrent status updates on same order (ensure atomicity)
  - Verify stock is properly restored after cancellation by comparing before/after values

---

### Wave 6: REST API Controllers with Idempotency-Key Support

- [x] 6.1 Create OrderController class with constructor injection
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Use `@RequiredArgsConstructor` (Lombok) for dependency injection
  - Inject OrderService dependency

- [x] 6.2 Implement POST /api/v1/orders endpoint with Idempotency-Key header
  - _Requirements: 1.1-1.13, 2.1-2.6_
  - Accept `@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey`
  - Accept `@Valid CreateOrderRequest` body for validation
  - Validate Idempotency-Key is provided and ≤ 64 characters
  - Call orderService.createOrder(request, idempotencyKey)
  - Return ResponseEntity with 201 Created status
  - Include Location header with new order URI (optional but recommended)

- [x] 6.3 Implement GET /api/v1/orders/{id} endpoint
  - _Requirements: 2.1-2.6_
  - Accept pathVariable `id`
  - Call orderService.getOrderDetails()
  - Return ResponseEntity with 200 OK status

- [x] 6.4 Implement PUT /api/v1/orders/{id}/status endpoint
  - _Requirements: 3.1-3.16_
  - Accept pathVariable `id` and `@Valid UpdateOrderStatusRequest` body
  - Call orderService.updateOrderStatus()
  - Return ResponseEntity with 200 OK status

- [x] 6.5 Write integration tests for OrderController
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Test HTTP status codes for success cases (201, 200)
  - Test HTTP status codes for error cases (400, 404, 409)
  - Test request/response serialization and deserialization
  - Test Idempotency-Key header validation (required, max 64 chars)
  - Test all three endpoints with realistic payloads and concurrent requests
  - Test idempotent retry returns same response without duplicate processing

---

### Wave 7: Documentation & Compliance

- [x] 7.1 Add JavaDoc comments to Order and OrderItem entities
  - _Requirements: All_
  - Document purpose, fields, and relationships
  - Include references to related business logic
  - Document idempotency_key field and its role in duplicate prevention

- [x] 7.2 Add JavaDoc comments to OrderService and OrderTransactionalService classes
  - _Requirements: All_
  - Document each method: parameters, return value, exceptions
  - Include requirement traceability
  - Explain idempotency handling and pessimistic locking strategy

- [x] 7.3 Add JavaDoc comments to OrderController class
  - _Requirements: All_
  - Document each endpoint: HTTP method, path, parameters, responses
  - Include business meaning and Idempotency-Key header usage
  - Document 201 vs 200 responses for idempotent requests

- [x] 7.4 Add inline comments to complex business logic
  - _Requirements: 1.8, 1.9, 2.3, 2.4, 2.5, 3.1, 3.2, 3.11, 3.12_
  - Explain transaction atomicity guarantees
  - Explain stock deduction and restoration logic
  - Explain pessimistic lock ordering (ascending productId)
  - Explain idempotency cache logic and race condition handling
  - Explain DataIntegrityViolationException catching for duplicate keys

- [x] 7.5 Verify compliance with project steering rules
  - _Steering: coding-standards.md, structure.md, api-design.md_
  - Confirm 3-tier architecture (Controller → Service → Repository)
  - Verify no JPA entities exposed in API responses (only DTOs/records)
  - Confirm constructor injection via Lombok `@RequiredArgsConstructor`
  - Verify error handling via ResponseStatusException and GlobalExceptionHandler
  - Confirm read/write transaction annotations applied correctly
  - Verify pessimistic lock usage aligns with database design
  - Confirm Idempotency-Key header validation and storage

---

### Wave 8: Acceptance Testing & Handoff

- [ ] 8.1 Run all unit and integration tests with coverage report
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Verify all tests pass
  - Achieve >80% code coverage for service and controller

- [ ] 8.2 Perform manual API testing with realistic scenarios
  - _Requirements: 1.1-1.13, 2.1-2.6, 3.1-3.16_
  - Create order with valid data
  - Retrieve order details
  - Update order through status lifecycle
  - Cancel order and verify stock restoration
  - Trigger each validation error scenario

- [x] 8.3 Write concurrent order creation tests with stock limit
  - _Requirements: 1.4, 1.9, 3.1, 3.3, 3.5, 3.6_
  - Test 10+ concurrent threads creating orders on limited stock
  - Verify atomicity (stock never goes negative)
  - Verify total deductions match expected stock reduction
  - Verify no race conditions or deadlocks occur
  - Verify pessimistic locks prevent overselling

- [ ] 8.4 Write idempotency tests for duplicate Idempotency-Key
  - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6_
  - Test successful order creation with Idempotency-Key
  - Retry same request with same Idempotency-Key
  - Verify second request returns HTTP 200/201 with same OrderResponse
  - Verify stock is NOT deducted twice
  - Verify only one order exists in database (UNIQUE constraint enforced)
  - Test fast-path caching (second request hits findByIdempotencyKey cache)
  - Test race condition (two concurrent requests with same key → one succeeds, one caught)

- [x] 8.5 Write concurrent idempotency tests
  - _Requirements: 2.1-2.6, 3.1-3.6_
  - Test two concurrent requests with identical Idempotency-Key
  - Verify only one order is created (database UNIQUE constraint prevents duplicate)
  - Verify DataIntegrityViolationException is caught by OrderService
  - Verify both requests return valid OrderResponse
  - Verify stock deduction occurs exactly once
  - Test with 5+ concurrent requests on same key

- [ ] 8.6 Verify correctness properties
  - _Design: Correctness Properties_
  - Verify atomicity property with transaction failure simulation
  - Verify price immutability by comparing stored vs current prices
  - Verify total amount accuracy across multiple orders
  - Verify stock conservation (deductions = restorations)
  - Verify status transition validity
  - Verify timestamp ordering

- [ ] 8.7 Load testing and performance validation
  - _Design: Deployment Considerations_
  - Test concurrent order creation on limited stock (1000 requests on 100 stock)
  - Verify database connection pooling
  - Monitor transaction throughput (target: >100 orders/sec)
  - Verify pessimistic lock wait times are reasonable (<100ms)

- [ ] 8.8 Database migration verification
  - _Requirements: 6.1-6.7_
  - Apply all migrations (V1, V2, V3) to development database
  - Verify schema creation matches design
  - Verify indices are created (idempotency_key, customer_id, status)
  - Verify foreign key constraints work
  - Verify CHECK constraint on stock_quantity
  - Verify UNIQUE constraint on idempotency_key
  - Test constraint violations (attempt negative stock, duplicate key)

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
      "tasks": ["2.1", "2.2", "2.3", "2.4"]
    },
    {
      "id": 3,
      "tasks": ["3.1", "3.2", "3.3", "3.4", "3.5", "3.6"]
    },
    {
      "id": 4,
      "tasks": ["4.1", "4.2", "4.3", "4.4"]
    },
    {
      "id": 5,
      "tasks": ["5.1", "5.2", "5.3", "5.4", "5.5", "5.6"]
    },
    {
      "id": 6,
      "tasks": ["6.1", "6.2", "6.3", "6.4", "6.5"]
    },
    {
      "id": 7,
      "tasks": ["7.1", "7.2", "7.3", "7.4", "7.5"]
    },
    {
      "id": 8,
      "tasks": ["8.1", "8.2", "8.3", "8.4", "8.5", "8.6", "8.7", "8.8"]
    }
  ]
}
```

**Wave Flow Explanation**:
- **Wave 0**: Data model setup (entities, enums, repositories) - foundation for all other waves
- **Wave 1**: DTOs and exception classes - required by all service implementations
- **Wave 2**: Flyway V3 migration and ProductRepository pessimistic locking - critical for concurrency and idempotency
- **Wave 3**: Create Order with idempotency and locking - core order creation feature with duplicate prevention
- **Wave 4**: Get Order Details feature - depends on Order entities from Wave 0
- **Wave 5**: Update Order Status feature - depends on Order entities and Create Order atomicity patterns
- **Wave 6**: REST API controllers with Idempotency-Key header support - depends on all service implementations
- **Wave 7**: Documentation - can proceed in parallel with testing but after code is written
- **Wave 8**: Testing and verification - final acceptance testing includes concurrent and idempotency scenarios

## Notes

**Implementation Order**: Follow wave sequence strictly to maintain dependency integrity. Each wave should complete before the next begins, except where noted as parallelizable.

**Testing Strategy**: Each feature wave (3, 4, 5) includes both unit and integration tests. Wave 8 performs comprehensive acceptance testing including concurrent and idempotency scenarios.

**Code Quality**: All code must adhere to the project's steering rules (coding-standards.md, structure.md, api-design.md) including 3-tier architecture, constructor injection, and centralized exception handling.

**Stock Management**: Atomic transactions are critical for data consistency. Use `@Transactional` annotation on all methods that modify stock (createOrder and updateOrderStatus when cancelling). Pessimistic locking via `@Lock(LockModeType.PESSIMISTIC_WRITE)` prevents deadlocks and race conditions.

**Idempotency**: Store and validate Idempotency-Key (max 64 chars) for all create operations. Use database UNIQUE constraint to enforce idempotency at persistence layer. Catch DataIntegrityViolationException in service layer for race condition handling.

**Concurrency**: 
- ProductRepository.findAllByIdInForUpdate() acquires locks in ascending productId order to prevent circular waits and deadlocks
- OrderService.createOrder() implements fast-path caching for duplicate Idempotency-Keys
- Database CHECK constraint on stock_quantity provides final safety barrier against negative stock

**Traceability**: Each task includes requirement mappings (e.g., _Requirements: 1.1, 1.2_) to enable verification that all acceptance criteria are addressed.


# Design Document: Order Management Feature

## Overview

The Order Management feature provides a complete order lifecycle management system with three core operations:
1. **Create Order**: Validates customer and product existence, checks stock availability, creates order with status PENDING, captures unit prices, calculates totals, and atomically deducts stock
2. **Get Order Details**: Retrieves comprehensive order information including customer details, order items with historical unit prices, and totals
3. **Update Order Status**: Manages state transitions through the order lifecycle (PENDING → CONFIRMED → SHIPPED → DELIVERED) with support for cancellations and stock restoration

**Key Design Decisions**:
- Orders capture and store the product unit price at creation time, ensuring price history is preserved
- Stock operations (deduction and restoration) are atomic to maintain data consistency
- Order status transitions follow a strict lifecycle with terminal states (DELIVERED, CANCELLED)
- All validation failures return descriptive error responses via Spring's exception handling

---

## Architecture

### Layered Architecture

```mermaid
graph TD
    Controller["OrderController<br/>@RestController<br/>- POST /api/v1/orders<br/>- GET /api/v1/orders/{id}<br/>- PUT /api/v1/orders/{id}/status"]
    Service["OrderService<br/>@Service<br/>+ createOrder<br/>+ getOrderDetails<br/>+ updateOrderStatus"]
    Repository["OrderRepository<br/>+ save, findById<br/>ProductRepository<br/>+ findById<br/>CustomerRepository<br/>+ findById"]
    Entity["Order<br/>OrderItem<br/>Customer<br/>Product"]
    DB["PostgreSQL<br/>Database"]
    
    Controller -->|depends| Service
    Service -->|depends| Repository
    Repository -->|manages| Entity
    Entity -->|persisted| DB
```

### Component Interactions

**Create Order Flow**:
1. Controller receives `CreateOrderRequest` with customerId and items
2. Service validates customer, products, and stock availability
3. Service captures current product prices as unit prices
4. Service calculates total order amount
5. Service atomically deducts stock and creates order in PENDING status
6. Controller returns `OrderResponse` with 201 Created status

**Get Order Details Flow**:
1. Controller receives orderId
2. Service retrieves order and constructs response with historical prices
3. Service includes nested customer and order items data
4. Controller returns populated `OrderDetailsResponse` with 200 OK

**Update Order Status Flow**:
1. Controller receives orderId and new status
2. Service validates current status and target status transition
3. Service performs stock restoration if transitioning to CANCELLED
4. Service updates order status and timestamp
5. Controller returns updated `OrderResponse` with 200 OK

---

## Data Models

### Database Schema

#### Flyway Migrations

**V1__Create_customers_and_products_tables.sql**:
```sql
-- customers and products tables (existing)
CREATE TABLE customers (...);
CREATE TABLE products (...);
```

**V2__Create_orders_and_order_items_tables.sql**:
```sql
-- orders table: main order record
CREATE TABLE orders (
    id BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customers(id),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'CONFIRMED', 'SHIPPED', 'DELIVERED', 'CANCELLED')),
    total_amount NUMERIC(12,2) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- order_items table: individual line items with historical price
CREATE TABLE order_items (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(12,2) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- Indices for performance
CREATE INDEX idx_orders_customer_id ON orders(customer_id);
CREATE INDEX idx_orders_status ON orders(status);
CREATE INDEX idx_order_items_order_id ON order_items(order_id);
```

**V3__add_idempotency_and_stock_constraints.sql**:
```sql
-- 1. Add idempotency_key column to orders table for duplicate request prevention
ALTER TABLE orders
ADD COLUMN idempotency_key VARCHAR(64) UNIQUE NOT NULL;

-- 2. Add UNIQUE constraint on idempotency_key to enforce idempotency at database level
-- (UNIQUE constraint automatically creates an index for fast lookups)
-- ALTER TABLE orders
-- ADD CONSTRAINT uq_orders_idempotency_key UNIQUE (idempotency_key);
-- (Already created by UNIQUE in ADD COLUMN above)

-- 3. Add CHECK constraint on products table to prevent negative stock at database level
ALTER TABLE products
ADD CONSTRAINT chk_products_stock_non_negative CHECK (stock_quantity >= 0);
```

**Migration Notes**:
- V3 adds the `idempotency_key` VARCHAR(64) UNIQUE NOT NULL column to enforce idempotent order creation
- V3 adds CHECK constraint `(stock_quantity >= 0)` on products.stock_quantity as a final safety barrier against database-level negative stock insertion
- The UNIQUE constraint on idempotency_key automatically creates an index for efficient duplicate key detection
- When a duplicate Idempotency-Key is received, the database's UNIQUE constraint raises a `DataIntegrityViolationException` which is caught in OrderService and the original order is returned

### JPA Entity Classes

**Order Entity** (Aggregate Root):
```java
@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;
    
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OrderItem> items = new ArrayList<>();
    
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;
    
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;
    
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
    
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
```

**OrderItem Entity** (Value Object):
```java
@Entity
@Table(name = "order_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OrderItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;
    
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;
    
    @Column(nullable = false)
    private Integer quantity;
    
    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;
    
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
```

**OrderStatus Enum**:
```java
public enum OrderStatus {
    PENDING,      // Initial state
    CONFIRMED,    // Order confirmed by admin/system
    SHIPPED,      // Order shipped to customer
    DELIVERED,    // Terminal state - order delivered
    CANCELLED     // Terminal state - order cancelled (stock restored)
}
```

### DTOs

**CreateOrderRequest** (Immutable Record with Jakarta Validation):
```java
import jakarta.validation.constraints.*;
import jakarta.validation.Valid;

public record CreateOrderItemRequest(
    @NotNull(message = "Product ID must not be null")
    Long productId,
    
    @NotNull(message = "Quantity must not be null")
    @Min(value = 1, message = "Quantity must be greater than 0")
    Integer quantity
) {}

public record CreateOrderRequest(
    @NotNull(message = "Customer ID must not be null")
    Long customerId,
    
    @NotEmpty(message = "Items list must not be empty")
    @Valid
    List<CreateOrderItemRequest> items
) {}
```

**OrderResponse** (Immutable Record):
```java
public record OrderResponse(
    Long id,
    Long customerId,
    String status,
    BigDecimal totalAmount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {}
```

**OrderDetailsResponse** (Immutable Record):
```java
public record OrderItemDetailResponse(
    Long productId,
    String productName,
    Integer quantity,
    BigDecimal unitPrice
) {}

public record OrderDetailsResponse(
    Long orderId,
    Long customerId,
    String customerName,
    String customerEmail,
    String status,
    List<OrderItemDetailResponse> items,
    BigDecimal totalAmount,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {}
```

**UpdateOrderStatusRequest** (Immutable Record with Jakarta Validation):
```java
import jakarta.validation.constraints.*;

public record UpdateOrderStatusRequest(
    @NotBlank(message = "Status must not be blank")
    String status
) {}
```

---

## Business Logic & Algorithms

### Create Order Algorithm

```
FUNCTION createOrder(customerId, items, idempotencyKey):
    1. CALL findExistingOrder(idempotencyKey):
        a. IF Idempotency-Key exists in database → RETURN cached order response (fast-path, idempotent)
        b. ELSE continue to step 2
    
    2. BEGIN TRY:
        a. CALL createOrderInTransaction(customerId, items, idempotencyKey):
            i. VALIDATE customerId is not null → throw EntityNotFoundException if null
            ii. FOR EACH item IN items:
                - VALIDATE item.quantity > 0 → throw IllegalArgumentException if invalid
                - VALIDATE no duplicate productId in items → throw IllegalArgumentException if duplicate
            iii. FIND customer BY customerId → throw EntityNotFoundException if missing
            iv. Aggregate quantities by productId (handle duplicate productId entries)
            v. FIND products BY productIds WITH PESSIMISTIC_WRITE LOCK ORDER BY id ASC:
                - Use ProductRepository.findAllByIdInForUpdate(sortedIds)
                - Locks acquired in ascending ID order to prevent deadlock
            vi. FOR EACH product IN lockedProducts:
                - IF product.stockQuantity < requestedQty → throw IllegalStateException
            vii. FOR EACH product IN lockedProducts:
                - product.stockQuantity -= requestedQty
                - Capture currentPrice = product.price as unitPrice
                - Create OrderItem(product, quantity, unitPrice)
            viii. Calculate totalAmount = SUM(unitPrice × quantity)
            ix. Create Order(customer, items, totalAmount, idempotencyKey, status=PENDING)
            x. SAVE product stock updates (held within transaction lock)
            xi. CALL orderRepository.saveAndFlush(order) → forces immediate INSERT
                - If Idempotency-Key is duplicate, database UNIQUE constraint raises DataIntegrityViolationException
            xii. RETURN Order
    
    3. CATCH DataIntegrityViolationException → another thread inserted same Idempotency-Key:
        a. CALL findExistingOrder(idempotencyKey)
        b. RETURN cached order response (idempotent, no duplicate stock deduction)
        c. OR throw exception if order still not found (should not occur)
    
    4. RETURN OrderResponse
```

**Validates**: Requirements 1.1-1.13, 2.1-2.6, 3.1-3.3

**Key Atomicity Guarantees**:
- All stock deductions occur within single database transaction
- Idempotency-Key UNIQUE constraint enforced by database
- Pessimistic locks held on all products until transaction completes
- No stock deduction occurs on duplicate Idempotency-Key (DataIntegrityViolationException caught)
- Deadlock prevention via ascending productId lock ordering

### Get Order Details Algorithm

```
FUNCTION getOrderDetails(orderId):
    1. FIND order BY orderId → throw ResponseStatusException(NOT_FOUND) if missing
    2. FETCH order.customer (eager load or manual fetch)
    3. FETCH order.items and each item.product (handle LAZY loading)
    4. FOR EACH orderItem IN order.items:
        a. Map to OrderItemDetailResponse(product.id, product.name, orderItem.quantity, orderItem.unitPrice)
    5. MAP order TO OrderDetailsResponse including all nested data
    6. RETURN OrderDetailsResponse
```

**Validates**: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 2.6

### Update Order Status Algorithm

```
FUNCTION updateOrderStatus(orderId, newStatus):
    1. FIND order BY orderId → throw EntityNotFoundException if missing
    2. VALIDATE newStatus is valid enum value → throw IllegalArgumentException if invalid
    3. VALIDATE newStatus ≠ order.status → throw IllegalArgumentException for self-transition
    4. VALIDATE isValidTransition(order.status, newStatus):
        a. IF order.status = PENDING:
            - Allow transition to: CONFIRMED, CANCELLED
        b. IF order.status = CONFIRMED:
            - Allow transition to: SHIPPED, CANCELLED
        c. IF order.status = SHIPPED:
            - Allow transition to: DELIVERED
        d. IF order.status = DELIVERED:
            - Reject all transitions (terminal state)
        e. IF order.status = CANCELLED:
            - Reject all transitions (terminal state)
        → Throw IllegalArgumentException if not allowed
    5. BEGIN TRANSACTION:
        a. IF newStatus = CANCELLED:
            i. FOR EACH orderItem IN order.items:
                - product = orderItem.product
                - product.stockQuantity += orderItem.quantity
                - (Note: Product updates within transaction are persisted with order changes)
        b. order.status = newStatus
        c. order.updatedAt = NOW()
        d. SAVE order
    6. RETURN OrderResponse with updated status and timestamp
    7. CATCH exception → rollback transaction, propagate exception
```

**Validates**: Requirements 3.1-3.3, 5.1-5.16

**Note on Concurrency**: 
- Current implementation does NOT use pessimistic locking during status update
- If concurrency on cancellation becomes an issue, ProductRepository.findAllByIdInForUpdate() can be integrated similar to createOrder
- For now, relies on order-level transaction isolation and product-level CHECK constraint

---

## Error Handling

### Exception Strategy

The Order Management feature uses `ResponseStatusException` to align with the existing project pattern. All error conditions are handled via ResponseStatusException thrown from the Service layer, which are automatically caught by the existing `GlobalExceptionHandler` and converted to standardized `ErrorResponse` records.

### Service Layer Exceptions

All exceptions are thrown from OrderService as `ResponseStatusException` with appropriate HTTP status codes:

```java
// Customer not found
throw new ResponseStatusException(HttpStatus.NOT_FOUND, 
    "Không tìm thấy khách hàng ID: " + customerId);

// Product not found
throw new ResponseStatusException(HttpStatus.NOT_FOUND, 
    "Không tìm thấy sản phẩm ID: " + productId);

// Order not found
throw new ResponseStatusException(HttpStatus.NOT_FOUND, 
    "Không tìm thấy đơn hàng ID: " + orderId);

// Insufficient stock
throw new ResponseStatusException(HttpStatus.CONFLICT, 
    String.format("Không đủ tồn kho cho sản phẩm ID %d. Yêu cầu: %d, Có sẵn: %d", 
        productId, requested, available));

// Duplicate product ID in items
throw new ResponseStatusException(HttpStatus.BAD_REQUEST, 
    "Mã sản phẩm bị trùng lặp trong danh sách items: " + productId);

// Invalid status transition
throw new ResponseStatusException(HttpStatus.BAD_REQUEST, 
    String.format("Không thể chuyển trạng thái từ %s thành %s", currentStatus, targetStatus));
```

### Global Exception Handler Integration

The existing `GlobalExceptionHandler` automatically handles:
- `ResponseStatusException`: Returns `ErrorResponse` record with status, message, and timestamp
- `MethodArgumentNotValidException`: Returns validation errors with field-level messages

**ErrorResponse Format** (from GlobalExceptionHandler):
```json
{
  "status": 400,
  "message": "Detailed error description",
  "timestamp": "2024-12-21T10:30:45.123456"
}
```

**Validation Error Format** (from GlobalExceptionHandler):
```json
{
  "status": 400,
  "errors": {
    "customerId": "Customer ID must not be null",
    "items": "Items list must not be empty"
  },
  "timestamp": "2024-12-21T10:30:45.123456"
}
```

---

## Repository & Transaction Management

### ProductRepository

```java
@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {
    boolean existsBySku(String sku);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id IN :ids ORDER BY p.id ASC")
    List<Product> findAllByIdInForUpdate(@Param("ids") List<Long> ids);
}
```

**Key Methods**:
- `findAllByIdInForUpdate(List<Long> ids)`: Fetches products by their IDs with:
  - `@Lock(LockModeType.PESSIMISTIC_WRITE)`: Acquires exclusive database locks (SELECT ... FOR UPDATE)
  - `ORDER BY p.id ASC`: Ensures locks are acquired in ascending ID order to prevent deadlocks during concurrent operations
  - Used during order creation for stock validation and during order cancellation for stock restoration

### OrderRepository

```java
@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findByCustomer(Customer customer);
    List<Order> findByStatus(OrderStatus status);
    Optional<Order> findByIdempotencyKey(String idempotencyKey);
}
```

### Service Layer Transactions

#### OrderTransactionalService

```java
@Service
@RequiredArgsConstructor
public class OrderTransactionalService {
    
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    
    @Transactional(rollbackFor = Exception.class)
    public Order createOrderInTransaction(CreateOrderRequest request, String idempotencyKey) {
        // 1. Validate customer exists
        Customer customer = customerRepository.findById(request.getCustomerId())
                .orElseThrow(() -> new EntityNotFoundException("Customer not found with id: " + request.getCustomerId()));
        
        // 2. Aggregate quantities by productId (handle duplicate products from client)
        Map<Long, Integer> quantityByProductId = new LinkedHashMap<>();
        for (OrderItemRequest itemReq : request.getItems()) {
            quantityByProductId.merge(itemReq.getProductId(), itemReq.getQuantity(), Integer::sum);
        }
        
        // 3. Acquire pessimistic locks in ascending productId order to prevent deadlock
        List<Long> sortedProductIds = quantityByProductId.keySet().stream()
                .sorted()
                .toList();
        
        List<Product> lockedProducts = productRepository.findAllByIdInForUpdate(sortedProductIds);
        if (lockedProducts.size() != sortedProductIds.size()) {
            throw new EntityNotFoundException("One or more products were not found");
        }
        
        // 4. Build product map for efficient lookup
        Map<Long, Product> productMap = lockedProducts.stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        
        // 5. Create Order and validate stock
        Order order = Order.builder()
                .customer(customer)
                .idempotencyKey(idempotencyKey)
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.ZERO)
                .build();
        
        BigDecimal totalAmount = BigDecimal.ZERO;
        
        for (Map.Entry<Long, Integer> entry : quantityByProductId.entrySet()) {
            Long productId = entry.getKey();
            Integer requestedQty = entry.getValue();
            Product product = productMap.get(productId);
            
            if (product.getStockQuantity() < requestedQty) {
                throw new IllegalStateException(
                        String.format("Insufficient stock for product '%s' (id=%d). Available: %d, Requested: %d",
                                product.getName(), product.getId(), product.getStockQuantity(), requestedQty)
                );
            }
            
            // Deduct stock (held within transaction lock)
            product.setStockQuantity(product.getStockQuantity() - requestedQty);
            
            // Create order item with captured unit price
            OrderItem orderItem = OrderItem.builder()
                    .product(product)
                    .quantity(requestedQty)
                    .unitPrice(product.getPrice())
                    .build();
            
            order.addItem(orderItem);
            totalAmount = totalAmount.add(product.getPrice().multiply(BigDecimal.valueOf(requestedQty)));
        }
        
        order.setTotalAmount(totalAmount);
        
        // saveAndFlush forces INSERT immediately to catch UNIQUE constraint violation on duplicate idempotency_key
        return orderRepository.saveAndFlush(order);
    }
}
```

**Responsibilities**:
- Encapsulates all transactional logic for order creation
- Acquires pessimistic locks on products in ascending ID order (deadlock prevention)
- Performs stock validation and deduction atomically
- Throws `DataIntegrityViolationException` when duplicate Idempotency-Key is received (caught by OrderService)
- Uses `@Transactional(rollbackFor = Exception.class)` to rollback all changes on any exception

#### OrderService

```java
@Service
@RequiredArgsConstructor
public class OrderService {
    
    private final OrderRepository orderRepository;
    private final OrderTransactionalService orderTransactionalService;
    
    @Transactional(readOnly = true)
    public Optional<OrderResponse> findExistingOrder(String idempotencyKey) {
        return orderRepository.findByIdempotencyKey(idempotencyKey)
                .map(OrderResponse::from);
    }
    
    public OrderResponse createOrder(CreateOrderRequest request, String idempotencyKey) {
        // 1. Fast-path: If Idempotency-Key exists, return cached order
        Optional<OrderResponse> existing = findExistingOrder(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }
        
        // 2. Attempt new order creation with separate transaction
        try {
            Order savedOrder = orderTransactionalService.createOrderInTransaction(request, idempotencyKey);
            return OrderResponse.from(savedOrder);
        } catch (DataIntegrityViolationException ex) {
            // 3. Handle race condition: another thread inserted same Idempotency-Key
            // Return existing order instead of throwing exception
            return findExistingOrder(idempotencyKey)
                    .orElseThrow(() -> ex);
        }
    }
    
    @Transactional(readOnly = true)
    public OrderDetailsResponse getOrderDetails(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Order not found with id: " + orderId));
        return OrderDetailsResponse.from(order);
    }
    
    @Transactional
    public OrderResponse updateOrderStatus(Long orderId, UpdateOrderStatusRequest request) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Order not found with id: " + orderId));
        
        OrderStatus newStatus = OrderStatus.valueOf(request.status().toUpperCase());
        validateStatusTransition(order.getStatus(), newStatus);
        
        if (newStatus == OrderStatus.CANCELLED) {
            restoreStock(order);
        }
        
        order.setStatus(newStatus);
        order.setUpdatedAt(LocalDateTime.now());
        Order updatedOrder = orderRepository.save(order);
        
        return OrderResponse.from(updatedOrder);
    }
    
    private void validateStatusTransition(OrderStatus current, OrderStatus target) {
        if (current == target) {
            throw new IllegalArgumentException("Cannot transition to the same status");
        }
        
        boolean valid = switch (current) {
            case PENDING -> target == OrderStatus.CONFIRMED || target == OrderStatus.CANCELLED;
            case CONFIRMED -> target == OrderStatus.SHIPPED || target == OrderStatus.CANCELLED;
            case SHIPPED -> target == OrderStatus.DELIVERED;
            case DELIVERED, CANCELLED -> false; // Terminal states
        };
        
        if (!valid) {
            throw new IllegalArgumentException(
                    String.format("Invalid status transition from %s to %s", current, target)
            );
        }
    }
    
    private void restoreStock(Order order) {
        for (OrderItem item : order.getItems()) {
            Product product = item.getProduct();
            product.setStockQuantity(product.getStockQuantity() + item.getQuantity());
            // Note: Product updates within OrderService transaction are persisted with order changes
        }
    }
}
```

**Responsibilities**:
- Orchestrates order creation with idempotency handling
- Catches `DataIntegrityViolationException` from `OrderTransactionalService` when duplicate Idempotency-Key is encountered
- Returns the original order response on duplicate key (idempotent behavior)
- Implements read-only queries and status transitions
- Delegates transactional stock operations to `OrderTransactionalService`

---

## API Endpoints

### 1. Create Order
- **Endpoint**: `POST /api/v1/orders`
- **Request**: `CreateOrderRequest` (customerId, items array)
- **Success Response**: `201 Created` with `OrderResponse`
- **Error Responses**:
  - `400 Bad Request`: Empty items, duplicate productId, invalid quantities, null fields
  - `404 Not Found`: Customer or product not found
  - `409 Conflict`: Insufficient stock

### 2. Get Order Details
- **Endpoint**: `GET /api/v1/orders/{id}`
- **Request**: Path parameter `id`
- **Success Response**: `200 OK` with `OrderDetailsResponse`
- **Error Response**:
  - `404 Not Found`: Order not found

### 3. Update Order Status
- **Endpoint**: `PUT /api/v1/orders/{id}/status`
- **Request**: Path parameter `id`, body `UpdateOrderStatusRequest`
- **Success Response**: `200 OK` with `OrderResponse`
- **Error Responses**:
  - `400 Bad Request`: Invalid status value, self-transition, invalid status transition
  - `404 Not Found`: Order not found

---

## Testing Strategy

### Unit Tests (Service Layer)
- **CreateOrder**: Valid order creation, stock deduction, error cases (customer not found, product not found, insufficient stock, duplicate product ID, invalid quantities)
- **GetOrderDetails**: Successful retrieval, order not found, data correctness
- **UpdateOrderStatus**: Valid transitions, invalid transitions, stock restoration on cancel, terminal state handling

### Integration Tests (Controller + Service + Repository)
- **Create Order**: Full flow with database persistence and stock updates
- **Get Order Details**: Verify historical prices are correctly stored and retrieved
- **Update Order Status**: Verify status changes persist and stock is restored on cancellation

### Edge Cases
- Concurrent order creation on limited stock
- Order creation and cancellation in quick succession
- Status update attempts from terminal states
- Retrieval of orders with multiple items

---

## Components and Interfaces

### OrderTransactionalService Component

**Purpose**: Encapsulates all transactional operations for order creation with explicit exception handling and pessimistic locking.

**Implementation**: `OrderTransactionalService` (concrete class with no interface)
- **Dependencies**: 
  - `OrderRepository` (for order persistence)
  - `ProductRepository` (for product lookup and stock checks with pessimistic locks)
  - `CustomerRepository` (for customer validation)
- **Responsibilities**:
  - Acquire pessimistic locks on products in ascending ID order (deadlock prevention via `findAllByIdInForUpdate`)
  - Validate customer and product existence
  - Validate stock availability
  - Deduct stock atomically for all products
  - Capture unit prices at order creation time
  - Handle transaction atomicity with `@Transactional(rollbackFor = Exception.class)`
  - Throw `DataIntegrityViolationException` on duplicate Idempotency-Key (caught by OrderService)

**Service Method**:
```java
@Transactional(rollbackFor = Exception.class)
public Order createOrderInTransaction(CreateOrderRequest request, String idempotencyKey)
```

**Key Features**:
- Uses Spring AOP proxy pattern: separate `@Transactional` service for transaction boundary
- Pessimistic locking via `@Lock(LockModeType.PESSIMISTIC_WRITE)` on products
- Lock ordering by productId ASC prevents deadlocks
- `saveAndFlush()` forces immediate database INSERT to trigger UNIQUE constraint violation if duplicate Idempotency-Key

### OrderService Component

**Purpose**: Orchestrates idempotency handling and delegates transactional operations to `OrderTransactionalService`.

**Implementation**: `OrderService` (concrete class with no interface)
- **Dependencies**: 
  - `OrderRepository` (for order retrieval and idempotency key lookup)
  - `OrderTransactionalService` (for transactional order creation)
- **Responsibilities**:
  - Implement idempotent order creation with Idempotency-Key
  - Fast-path: return cached order if Idempotency-Key exists
  - Catch `DataIntegrityViolationException` on duplicate key race conditions
  - Manage order retrieval and status transitions
  - Perform read-only queries with `@Transactional(readOnly = true)`

**Service Methods**:
```java
public OrderResponse createOrder(CreateOrderRequest request, String idempotencyKey)

@Transactional(readOnly = true)
public Optional<OrderResponse> findExistingOrder(String idempotencyKey)

@Transactional(readOnly = true)
public OrderDetailsResponse getOrderDetails(Long orderId)

@Transactional
public OrderResponse updateOrderStatus(Long orderId, UpdateOrderStatusRequest request)
```

**Key Features**:
- Idempotency pattern: check cache first, then attempt creation
- Exception handling: catches `DataIntegrityViolationException` and retries lookup
- Delegates transactional stock operations to separate service (clean AOP proxy boundaries)
- Implements status transition validation and stock restoration on cancellation

### OrderController Component

**Interface Definition**:
```java
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {
    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
        @RequestHeader(value = "Idempotency-Key") String idempotencyKey,
        @Valid @RequestBody CreateOrderRequest request
    );
    
    @GetMapping("/{id}")
    public ResponseEntity<OrderDetailsResponse> getOrderDetails(@PathVariable Long id);
    
    @PutMapping("/{id}/status")
    public ResponseEntity<OrderResponse> updateOrderStatus(
        @PathVariable Long id,
        @Valid @RequestBody UpdateOrderStatusRequest request
    );
}
```

**Responsibilities**:
- Route HTTP requests to appropriate service methods
- Apply `@Valid` annotation for input validation
- Extract and pass Idempotency-Key header to service
- Return appropriate HTTP status codes and response entities
- Handle `@PathVariable` and `@RequestBody` parameters

### Data Access Components

**OrderRepository**:
- Extends `JpaRepository<Order, Long>`
- Methods: `save()`, `findById()`, `findByCustomer()`, `findByStatus()`, `findByIdempotencyKey()`
- Supports efficient lookup by Idempotency-Key with database index

**ProductRepository**:
- Extends `JpaRepository<Product, Long>`
- Methods: `save()`, `findById()`, `existsBySku()`, `findAllByIdInForUpdate(List<Long> ids)`
- Key method: `findAllByIdInForUpdate()` with pessimistic write locking
  - Uses `@Lock(LockModeType.PESSIMISTIC_WRITE)` for exclusive database locks
  - Orders by productId ASC to prevent deadlocks
  - Returns locked products within transaction scope

**CustomerRepository** (existing):
- Used to validate customer existence

---

## Correctness Properties

This feature is primarily data-driven with procedural state transitions. The following properties ensure correctness:

### Property 1: Order Atomicity
**Property**: For any successful order creation, either all products' stock is deducted or none are deducted.

**Validates: Requirements 1.8, 1.9**

**Property**: For any successful order cancellation, either all products' stock is restored or none are restored.

**Validates: Requirements 3.11, 3.12**

**Test Strategy**: 
- Integration tests with simulated transaction failures
- Verify rollback behavior when product not found mid-transaction
- Verify rollback behavior when stock update fails

### Property 2: Price Immutability
**Property**: For any order, each order item's unit price equals the product's price at order creation time and remains unchanged throughout the order lifecycle.

**Validates: Requirements 1.6**

**Test Strategy**:
- Create order, verify unit prices match product prices at that moment
- Update product price after order creation, retrieve order and verify stored prices unchanged
- Compare stored prices with new product prices

### Property 3: Total Amount Accuracy
**Property**: The order's total amount equals the sum of (unit price × quantity) for all order items.

**Validates: Requirements 1.7**

**Test Strategy**:
- Create orders with varying quantities and prices
- Verify calculated total matches expected sum
- Test with edge cases: single item, multiple items, large quantities

### Property 4: Stock Conservation
**Property**: For any product, the cumulative stock deductions equal cumulative stock restorations across all orders.

**Validates: Requirements 1.8, 3.11**

**Test Strategy**:
- Create order (deduct), cancel order (restore), verify stock returns to original
- Create multiple orders, cancel some, verify net stock change is correct
- Track stock history for a product across multiple order operations

### Property 5: Status Transition Validity
**Property**: Any order's status can only transition through valid paths: PENDING → {CONFIRMED, CANCELLED}, CONFIRMED → {SHIPPED, CANCELLED}, SHIPPED → DELIVERED, with DELIVERED and CANCELLED as terminal states.

**Validates: Requirements 3.2-3.11, 3.14**

**Test Strategy**:
- Attempt all 25 possible status transitions (5 states × 5 target states)
- Verify only 5 valid transitions succeed
- Verify 20 invalid transitions are rejected with descriptive error
- Verify terminal states (DELIVERED, CANCELLED) cannot transition further

### Property 6: Timestamp Ordering
**Property**: For any order, updatedAt ≥ createdAt, and updatedAt only advances with status changes.

**Validates: Requirements 3.15**

**Test Strategy**:
- Verify createdAt and updatedAt are set on creation
- Update status and verify updatedAt changes
- Verify updatedAt never decreases
- Compare timestamps across status transitions

---

## Deployment Considerations

- Database migrations to create new `orders` and `order_items` tables
- Indices on `customer_id`, `status`, and `order_id` for query performance
- Connection pooling for handling concurrent order operations
- Transaction log configuration for ensuring ACID compliance

---

## Traceability

| Requirement | Design Element |
|------------|----------------|
| 1.1 - 1.4  | createOrder validation logic |
| 1.5 - 1.9  | createOrder atomic transaction |
| 1.10 - 1.13 | Input validation & error handling |
| 2.1 - 2.6  | getOrderDetails retrieval logic |
| 3.1 - 3.5  | Valid status transitions in updateOrderStatus |
| 3.6 - 3.11 | Invalid transitions & cancellation logic |
| 3.12 - 3.16 | Atomic restoration & response handling |

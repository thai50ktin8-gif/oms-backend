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
FUNCTION createOrder(customerId, items):
    1. VALIDATE customerId is not null → throw ResponseStatusException if null
    2. VALIDATE items list is not empty and not null → throw ResponseStatusException if empty/null
    3. FOR EACH item IN items:
        a. VALIDATE item.quantity > 0 → throw ResponseStatusException if invalid
        b. VALIDATE no duplicate productId in items → throw ResponseStatusException if duplicate
    4. FIND customer BY customerId → throw ResponseStatusException(NOT_FOUND) if missing
    5. FOR EACH item IN items:
        a. FIND product BY productId → throw ResponseStatusException(NOT_FOUND) if missing
        b. IF product.stockQuantity < item.quantity → throw ResponseStatusException(CONFLICT) with stock details
    6. BEGIN TRANSACTION:
        a. FOR EACH item IN items:
            i. Capture currentPrice = product.price as unitPrice
            ii. Create OrderItem(product, item.quantity, unitPrice)
        b. Calculate totalAmount = SUM(unitPrice × quantity) for all items
        c. Create Order(customer, items, totalAmount, status=PENDING)
        d. SAVE order
        e. FOR EACH item IN items:
            i. product.stockQuantity -= item.quantity
            ii. SAVE product
    7. RETURN OrderResponse
    8. CATCH exception → rollback transaction, propagate exception
```

**Validates**: Requirements 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.9, 1.10, 1.11, 1.12, 1.13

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
    1. FIND order BY orderId → throw ResponseStatusException(NOT_FOUND) if missing
    2. VALIDATE newStatus is valid enum value → throw ResponseStatusException(BAD_REQUEST) if invalid
    3. VALIDATE newStatus ≠ order.status → throw ResponseStatusException(BAD_REQUEST) for self-transition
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
        → Throw ResponseStatusException(BAD_REQUEST) if not allowed
    5. BEGIN TRANSACTION:
        a. IF newStatus = CANCELLED:
            i. FOR EACH orderItem IN order.items:
                - product = orderItem.product
                - product.stockQuantity += orderItem.quantity
                - SAVE product
        b. order.status = newStatus
        c. order.updatedAt = NOW()
        d. SAVE order
    6. RETURN OrderResponse with updated status and timestamp
    7. CATCH exception → rollback transaction, propagate exception
```

**Validates**: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 3.10, 3.11, 3.12, 3.13, 3.14, 3.15, 3.16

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

### OrderRepository

```java
@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findByCustomer(Customer customer);
    List<Order> findByStatus(OrderStatus status);
}
```

### Service Layer Transactions

```java
@Service
@RequiredArgsConstructor
public class OrderService {
    
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final CustomerRepository customerRepository;
    
    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        // Business logic with @Transactional handles atomicity
        // Throws ResponseStatusException for all error cases
    }
    
    @Transactional(readOnly = true)
    public OrderDetailsResponse getOrderDetails(Long orderId) {
        // Read-only operations
        // Throws ResponseStatusException for not found
    }
    
    @Transactional
    public OrderResponse updateOrderStatus(Long orderId, UpdateOrderStatusRequest request) {
        // Write operations with atomicity
        // Throws ResponseStatusException for all error cases
    }
}
```

**Transaction Guarantees**:
- `@Transactional` ensures atomicity for stock deductions in createOrder
- `@Transactional` ensures atomicity for stock restorations in updateOrderStatus (cancellation)
- `@Transactional(readOnly = true)` optimizes read-only queries
- All exceptions are automatically caught by GlobalExceptionHandler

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

### OrderService Component

**Implementation**: `OrderService` (concrete class with no interface)
- **Dependencies**: 
  - `OrderRepository` (for order persistence)
  - `ProductRepository` (for product lookup and stock checks)
  - `CustomerRepository` (for customer validation)
- **Responsibilities**:
  - Validate business rules (customer, product, stock existence)
  - Manage order lifecycle (creation, retrieval, status transitions)
  - Ensure data consistency through transactions
  - Throw `ResponseStatusException` for error cases with appropriate HTTP status codes

**Service Methods**:
```java
@Service
@RequiredArgsConstructor
public class OrderService {
    
    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request);
    
    @Transactional(readOnly = true)
    public OrderDetailsResponse getOrderDetails(Long orderId);
    
    @Transactional
    public OrderResponse updateOrderStatus(Long orderId, UpdateOrderStatusRequest request);
}
```

### OrderController Component

**Interface Definition**:
```java
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {
    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(@Valid @RequestBody CreateOrderRequest request);
    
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
- Return appropriate HTTP status codes and response entities
- Handle `@PathVariable` and `@RequestBody` parameters

### Data Access Components

**OrderRepository**:
- Extends `JpaRepository<Order, Long>`
- Methods: `save()`, `findById()`, `findByCustomer()`, `findByStatus()`

**ProductRepository** (existing):
- Used to find products and check stock quantity
- Must support finding by ID and updating stock quantity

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

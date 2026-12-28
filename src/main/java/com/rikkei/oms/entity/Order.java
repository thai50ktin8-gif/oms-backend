package com.rikkei.oms.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA entity representing an Order in the Order Management System.
 * 
 * This is the aggregate root for the order domain, managing the relationship
 * between customers and their ordered products. Each order maintains a list
 * of order items with captured unit prices at order creation time, ensuring
 * price history is preserved throughout the order lifecycle.
 * 
 * Order lifecycle follows a strict state machine:
 * PENDING → CONFIRMED → SHIPPED → DELIVERED (terminal)
 * PENDING/CONFIRMED → CANCELLED (terminal, triggers stock restoration)
 * 
 * @see OrderStatus
 * @see OrderItem
 * @see Customer
 */
@Entity
@Table(name = "orders", indexes = {
    @Index(name = "idx_orders_customer_id", columnList = "customer_id"),
    @Index(name = "idx_orders_status", columnList = "status")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order {

    /**
     * Unique identifier for the order. Auto-generated sequence.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Idempotency key for duplicate prevention.
     * Stores the Idempotency-Key from client requests to ensure
     * that duplicate requests are properly handled without creating
     * multiple orders. The database UNIQUE constraint enforces
     * uniqueness across all orders.
     */
    @Column(nullable = false, unique = true, length = 64)
    private String idempotencyKey;

    /**
     * The customer who placed this order.
     * Mandatory relationship - every order belongs to exactly one customer.
     * Uses LAZY loading to avoid unnecessary customer data loads.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    /**
     * Collection of items in this order.
     * Cascade ALL ensures items are created/updated/deleted with the order.
     * Orphan removal ensures items are deleted when removed from the collection.
     */
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<OrderItem> items = new ArrayList<>();

    /**
     * Current status of the order in its lifecycle.
     * Stored as VARCHAR in database using EnumType.STRING for readability.
     * Default value is PENDING when order is first created.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    /**
     * Total monetary amount for the order.
     * Calculated as sum of (unit_price × quantity) for all items.
     * Uses BigDecimal with precision 12 and scale 2 for monetary accuracy.
     */
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    /**
     * Timestamp when the order was created.
     * Set automatically by @PrePersist lifecycle callback.
     * Immutable - cannot be updated after creation.
     */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * Timestamp when the order was last updated.
     * Set automatically by @PrePersist and @PreUpdate lifecycle callbacks.
     * Updated whenever the order is modified (e.g., status change).
     */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /**
     * JPA lifecycle callback executed before entity is first persisted.
     * Initializes createdAt and updatedAt with current timestamp.
     * This ensures consistent timestamp initialization across all code paths.
     */
    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    /**
     * JPA lifecycle callback executed before entity is updated.
     * Updates the updatedAt timestamp to reflect the modification time.
     * This maintains an audit trail of when orders were last modified.
     */
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}

package com.rikkei.oms.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * JPA entity representing a line item within an Order.
 * 
 * This entity captures the details of a purchased product within an order,
 * including the quantity ordered and the unit price at the time of order creation.
 * The captured unit price serves as historical record of the product's price
 * at order creation time, ensuring price immutability across the order lifecycle.
 * 
 * This is considered a Value Object in the order aggregate, managed through
 * the Order entity with cascade operations and orphan removal.
 * 
 * @see Order
 * @see Product
 */
@Entity
@Table(name = "order_items", indexes = {
    @Index(name = "idx_order_items_order_id", columnList = "order_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OrderItem {

    /**
     * Unique identifier for the order item. Auto-generated sequence.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * The order this item belongs to.
     * Mandatory relationship - every order item belongs to exactly one order.
     * Uses LAZY loading to avoid loading entire order hierarchy unnecessarily.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    /**
     * Reference to the product that was ordered.
     * Uses LAZY loading to defer product data loading until needed.
     * Note: Product reference may become stale if product is deleted,
     * but productId is preserved as historical record.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    /**
     * Quantity of the product ordered in this line item.
     * Must be positive (enforced by CHECK constraint in database).
     * Captured at order creation time and never changed.
     */
    @Column(nullable = false)
    private Integer quantity;

    /**
     * Unit price of the product at the time this order was created.
     * This price is captured and frozen at order creation, ensuring
     * price history is preserved and not affected by future product price changes.
     * Uses BigDecimal with precision 12 and scale 2 for monetary accuracy.
     */
    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    /**
     * Timestamp when this order item was created.
     * Set automatically by @PrePersist lifecycle callback.
     * Immutable - cannot be updated after creation.
     */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * JPA lifecycle callback executed before entity is first persisted.
     * Initializes createdAt with current timestamp.
     */
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}

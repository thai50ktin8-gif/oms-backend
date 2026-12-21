package com.rikkei.oms.entity;

/**
 * Enum representing the lifecycle states of an order.
 * <p>
 * Order states follow a state machine pattern with the following valid transitions:
 * <ul>
 *   <li>PENDING → CONFIRMED, CANCELLED</li>
 *   <li>CONFIRMED → SHIPPED, CANCELLED</li>
 *   <li>SHIPPED → DELIVERED</li>
 *   <li>DELIVERED (terminal state - no transitions allowed)</li>
 *   <li>CANCELLED (terminal state - no transitions allowed)</li>
 * </ul>
 * </p>
 * <p>
 * The enum values are ordered to reflect the natural progression through the order lifecycle:
 * PENDING represents the initial state when an order is created, CONFIRMED represents
 * administrative confirmation, SHIPPED represents the order being sent to the customer,
 * DELIVERED represents successful delivery (a terminal state), and CANCELLED represents
 * a cancelled order with stock restoration (also a terminal state).
 * </p>
 *
 * @see com.rikkei.oms.entity.Order
 */
public enum OrderStatus {
    /**
     * Initial state: Order has been created but not yet confirmed.
     * Valid transitions: CONFIRMED, CANCELLED
     */
    PENDING,

    /**
     * Order has been confirmed and is awaiting shipment.
     * Valid transitions: SHIPPED, CANCELLED
     */
    CONFIRMED,

    /**
     * Order has been shipped and is in transit to the customer.
     * Valid transitions: DELIVERED
     */
    SHIPPED,

    /**
     * Terminal state: Order has been successfully delivered to the customer.
     * No further transitions are allowed.
     */
    DELIVERED,

    /**
     * Terminal state: Order has been cancelled with stock restored.
     * No further transitions are allowed.
     */
    CANCELLED
}

package com.rikkei.oms.repository;

import com.rikkei.oms.entity.Order;
import com.rikkei.oms.entity.OrderStatus;
import com.rikkei.oms.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA repository for Order entity.
 * 
 * Provides database access and querying capabilities for Order operations.
 * Extends JpaRepository to inherit CRUD operations (save, findById, delete, etc.)
 * and supports custom query methods for order-specific queries.
 * 
 * @see Order
 * @see JpaRepository
 */
@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    /**
     * Find all orders belonging to a specific customer.
     * 
     * @param customer the customer entity to search for
     * @return list of orders belonging to the customer
     */
    List<Order> findByCustomer(Customer customer);

    /**
     * Find all orders with a specific status.
     * 
     * @param status the order status to filter by
     * @return list of orders with the given status
     */
    List<Order> findByStatus(OrderStatus status);

    /**
     * Find an order by its idempotency key.
     * 
     * Supports idempotency detection for duplicate request handling.
     * Uses the UNIQUE index on idempotency_key column for fast lookup.
     * When a client retries a request with the same Idempotency-Key,
     * this method is used to retrieve the previously created order
     * and return it without re-processing the request.
     * 
     * @param idempotencyKey the idempotency key to search for (max 64 characters)
     * @return Optional containing the order if found, or empty if not found
     * 
     * @see Order#idempotencyKey
     * @see Requirements 2.4, 2.5
     */
    Optional<Order> findByIdempotencyKey(String idempotencyKey);
}

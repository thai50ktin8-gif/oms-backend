package com.rikkei.oms.repository;

import com.rikkei.oms.entity.Order;
import com.rikkei.oms.entity.OrderStatus;
import com.rikkei.oms.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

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
}

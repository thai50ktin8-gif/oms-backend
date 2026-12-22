package com.rikkei.oms.repository;

import com.rikkei.oms.entity.Product;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {
    boolean existsBySku(String sku);

    /**
     * Find all products by IDs with pessimistic write locking.
     * 
     * Acquires exclusive locks on products in ascending productId order to prevent deadlocks.
     * This method is critical for concurrent order creation with stock management.
     * 
     * @param ids list of product IDs to lock and retrieve
     * @return list of products with exclusive locks held, sorted by ID in ascending order
     * @see Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.6
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id IN :ids ORDER BY p.id ASC")
    List<Product> findAllByIdInForUpdate(@Param("ids") List<Long> ids);
}

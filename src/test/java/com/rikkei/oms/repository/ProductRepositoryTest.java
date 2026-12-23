package com.rikkei.oms.repository;

import com.rikkei.oms.entity.Product;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import com.rikkei.oms.integration.AbstractIntegrationTest;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for ProductRepository.
 * Tests pessimistic locking behavior for concurrent order creation scenarios.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class ProductRepositoryTest {
    
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = AbstractIntegrationTest.POSTGRES;

    @Autowired
    private ProductRepository productRepository;

    @Test
    void testFindAllByIdInForUpdateReturnsSortedByIdAscending() {
        // Arrange: Create products with IDs in random order
        Product product1 = productRepository.save(Product.builder()
                .sku("PROD-001")
                .name("Product 1")
                .price(BigDecimal.valueOf(100.00))
                .stockQuantity(50)
                .build());

        Product product3 = productRepository.save(Product.builder()
                .sku("PROD-003")
                .name("Product 3")
                .price(BigDecimal.valueOf(300.00))
                .stockQuantity(30)
                .build());

        Product product2 = productRepository.save(Product.builder()
                .sku("PROD-002")
                .name("Product 2")
                .price(BigDecimal.valueOf(200.00))
                .stockQuantity(40)
                .build());

        // Act: Query with IDs in random order [3, 1, 2]
        List<Long> requestedIds = List.of(product3.getId(), product1.getId(), product2.getId());
        List<Product> result = productRepository.findAllByIdInForUpdate(requestedIds);

        // Assert: Results should be sorted by ID in ascending order
        assertEquals(3, result.size(), "Should return all 3 products");
        assertEquals(product1.getId(), result.get(0).getId(), "First product should have smallest ID");
        assertEquals(product2.getId(), result.get(2).getId(), "Second product should have middle ID");
        assertEquals(product3.getId(), result.get(1).getId(), "Third product should have largest ID");
    }

    @Test
    void testFindAllByIdInForUpdateWithSingleProduct() {
        // Arrange
        Product product = productRepository.save(Product.builder()
                .sku("PROD-SINGLE")
                .name("Single Product")
                .price(BigDecimal.valueOf(99.99))
                .stockQuantity(100)
                .build());

        // Act
        List<Product> result = productRepository.findAllByIdInForUpdate(List.of(product.getId()));

        // Assert
        assertEquals(1, result.size());
        assertEquals(product.getId(), result.get(0).getId());
        assertEquals("Single Product", result.get(0).getName());
    }

    @Test
    void testFindAllByIdInForUpdateWithEmptyList() {
        // Act
        List<Product> result = productRepository.findAllByIdInForUpdate(List.of());

        // Assert
        assertTrue(result.isEmpty(), "Should return empty list when no IDs provided");
    }

    @Test
    void testFindAllByIdInForUpdateDoesNotReturnUnrequestedProducts() {
        // Arrange
        Product product1 = productRepository.save(Product.builder()
                .sku("PROD-A")
                .name("Product A")
                .price(BigDecimal.valueOf(50.00))
                .stockQuantity(100)
                .build());

        Product product2 = productRepository.save(Product.builder()
                .sku("PROD-B")
                .name("Product B")
                .price(BigDecimal.valueOf(75.00))
                .stockQuantity(80)
                .build());

        // Act: Request only product1
        List<Product> result = productRepository.findAllByIdInForUpdate(List.of(product1.getId()));

        // Assert: Should only return product1
        assertEquals(1, result.size());
        assertEquals(product1.getId(), result.get(0).getId());
        assertNotEquals(product2.getId(), result.get(0).getId());
    }

    @Test
    void testFindAllByIdInForUpdatePreservesProductData() {
        // Arrange
        Product product = productRepository.save(Product.builder()
                .sku("TEST-SKU-123")
                .name("Test Product Name")
                .price(BigDecimal.valueOf(123.45))
                .stockQuantity(42)
                .build());

        // Act
        List<Product> result = productRepository.findAllByIdInForUpdate(List.of(product.getId()));

        // Assert: All product data should be preserved
        Product retrieved = result.get(0);
        assertEquals("TEST-SKU-123", retrieved.getSku());
        assertEquals("Test Product Name", retrieved.getName());
        assertEquals(BigDecimal.valueOf(123.45), retrieved.getPrice());
        assertEquals(42, retrieved.getStockQuantity());
    }
}

package com.rikkei.oms.controller;

import com.rikkei.oms.dto.ProductRequest;
import com.rikkei.oms.dto.ProductResponse;
import com.rikkei.oms.service.ProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST Controller for managing products.
 * Handles CRUD operations for products through HTTP endpoints.
 */
@RestController
@RequestMapping("/api/v1/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    /**
     * Creates a new product.
     *
     * @param request the product creation request containing product details
     * @return ResponseEntity with HTTP 201 Created status and the created product response
     */
    @PostMapping
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody ProductRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(productService.create(request));
    }

    /**
     * Retrieves all products.
     *
     * @return ResponseEntity with HTTP 200 OK status and a list of all product responses
     */
    @GetMapping
    public ResponseEntity<List<ProductResponse>> getAll() {
        return ResponseEntity.ok(productService.getAll());
    }

    /**
     * Retrieves a product by its ID.
     *
     * @param id the product ID
     * @return ResponseEntity with HTTP 200 OK status and the product response
     * @throws org.springframework.web.server.ResponseStatusException if product not found
     */
    @GetMapping("/{id}")
    public ResponseEntity<ProductResponse> getById(@PathVariable Long id) {
        return ResponseEntity.ok(productService.getById(id));
    }

    /**
     * Updates an existing product.
     *
     * @param id the product ID to update
     * @param request the product update request containing updated product details
     * @return ResponseEntity with HTTP 200 OK status and the updated product response
     * @throws org.springframework.web.server.ResponseStatusException if product not found
     */
    @PutMapping("/{id}")
    public ResponseEntity<ProductResponse> update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return ResponseEntity.ok(productService.update(id, request));
    }

    /**
     * Deletes a product by its ID.
     *
     * @param id the product ID to delete
     * @return ResponseEntity with HTTP 204 No Content status
     * @throws org.springframework.web.server.ResponseStatusException if product not found
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return ResponseEntity.noContent().build();
    }
}

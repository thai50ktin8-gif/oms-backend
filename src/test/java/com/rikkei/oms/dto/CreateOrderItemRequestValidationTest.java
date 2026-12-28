package com.rikkei.oms.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for CreateOrderItemRequest DTO validation.
 * Validates that Jakarta validation annotations properly validate order item request data.
 *
 * <p>Uses a plain Jakarta Validator built from
 * {@link Validation#buildDefaultValidatorFactory()} so these tests boot no Spring
 * ApplicationContext and need no database/Testcontainers wiring.
 *
 * Requirements: 1.1, 1.2, 1.11, 1.12
 */
class CreateOrderItemRequestValidationTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void tearDownValidator() {
        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    /**
     * Test valid CreateOrderItemRequest passes validation.
     * Validates Requirement 1.1: Valid item in order
     */
    @Test
    void testValidCreateOrderItem_PassesValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(1L, 5);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertTrue(violations.isEmpty(), "Valid item should pass validation");
    }

    /**
     * Test null productId is rejected.
     * Validates Requirement 1.2: Product Existence Validation
     */
    @Test
    void testNullProductId_FailsValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(null, 5);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertFalse(violations.isEmpty(), "Null productId should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("productId")),
                "Violation should be for productId");
    }

    /**
     * Test null quantity is rejected.
     * Validates Requirement 1.11: Invalid Quantity Rejection
     */
    @Test
    void testNullQuantity_FailsValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(1L, null);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertFalse(violations.isEmpty(), "Null quantity should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("quantity")),
                "Violation should be for quantity");
    }

    /**
     * Test quantity zero is rejected.
     * Validates Requirement 1.11: Invalid Quantity Rejection (must be > 0)
     */
    @Test
    void testZeroQuantity_FailsValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(1L, 0);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertFalse(violations.isEmpty(), "Zero quantity should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("quantity") 
                    && v.getMessage().contains("1")),
                "Violation message should reference minimum value");
    }

    /**
     * Test negative quantity is rejected.
     * Validates Requirement 1.11: Invalid Quantity Rejection
     */
    @Test
    void testNegativeQuantity_FailsValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(1L, -5);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertFalse(violations.isEmpty(), "Negative quantity should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("quantity")),
                "Violation should be for quantity");
    }

    /**
     * Test minimum valid quantity (1) passes validation.
     */
    @Test
    void testMinimumQuantity_PassesValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(1L, 1);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertTrue(violations.isEmpty(), "Quantity of 1 should pass validation");
    }

    /**
     * Test large quantity passes validation.
     */
    @Test
    void testLargeQuantity_PassesValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(1L, 999999);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertTrue(violations.isEmpty(), "Large quantity should pass validation");
    }

    /**
     * Test various valid productIds pass validation.
     */
    @Test
    void testValidProductIds_PassValidation() {
        // Arrange - Various positive productIds
        Long[] validIds = {1L, 100L, 999999L, Long.MAX_VALUE};

        for (Long productId : validIds) {
            // Act
            CreateOrderItemRequest item = new CreateOrderItemRequest(productId, 5);
            Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

            // Assert
            assertTrue(violations.isEmpty(), 
                "ProductId " + productId + " should pass validation");
        }
    }

    /**
     * Test that both fields must be valid together.
     */
    @Test
    void testBothFieldsInvalid_FailsValidation() {
        // Arrange
        CreateOrderItemRequest item = new CreateOrderItemRequest(null, 0);

        // Act
        Set<ConstraintViolation<CreateOrderItemRequest>> violations = validator.validate(item);

        // Assert
        assertFalse(violations.isEmpty(), "Invalid item with both fields wrong should fail");
        assertEquals(2, violations.size(), "Should have violations for both fields");
    }
}

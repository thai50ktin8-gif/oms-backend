package com.rikkei.oms.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for CreateOrderRequest DTO validation.
 * Validates that Jakarta validation annotations properly validate request data.
 *
 * <p>Uses a plain Jakarta Validator built from
 * {@link Validation#buildDefaultValidatorFactory()} so these tests boot no Spring
 * ApplicationContext and need no database/Testcontainers wiring.
 *
 * Requirements: 1.1, 1.2, 1.10, 1.11, 1.12, 1.13
 */
class CreateOrderRequestValidationTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    private CreateOrderItemRequest validItem;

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

    @BeforeEach
    void setUp() {
        validItem = new CreateOrderItemRequest(1L, 5);
    }

    /**
     * Test valid CreateOrderRequest passes validation.
     * Validates Requirement 1.1: Valid order creation
     */
    @Test
    void testValidCreateOrderRequest_PassesValidation() {
        // Arrange
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(validItem));

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertTrue(violations.isEmpty(), "Valid request should pass validation");
    }

    /**
     * Test null customerId is rejected.
     * Validates Requirement 1.13: Null/Missing Field Rejection
     */
    @Test
    void testNullCustomerId_FailsValidation() {
        // Arrange
        CreateOrderRequest request = new CreateOrderRequest(null, List.of(validItem));

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Null customerId should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("customerId")),
                "Violation should be for customerId");
    }

    /**
     * Test empty items list is rejected.
     * Validates Requirement 1.10: Empty Items List Rejection
     */
    @Test
    void testEmptyItemsList_FailsValidation() {
        // Arrange
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of());

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Empty items list should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("items")),
                "Violation should be for items list");
    }

    /**
     * Test null items list is rejected.
     * Validates Requirement 1.13: Null/Missing Field Rejection
     */
    @Test
    void testNullItemsList_FailsValidation() {
        // Arrange
        CreateOrderRequest request = new CreateOrderRequest(1L, null);

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Null items list should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("items")),
                "Violation should be for items list");
    }

    /**
     * Test invalid item in list triggers nested @Valid validation.
     * Validates that @Valid annotation triggers validation of nested CreateOrderItemRequest.
     */
    @Test
    void testInvalidItemInList_FailsValidation() {
        // Arrange - Create request with invalid item (null productId)
        CreateOrderItemRequest invalidItem = new CreateOrderItemRequest(null, 5);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(invalidItem));

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Invalid nested item should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().contains("items")),
                "Violation should be in items collection");
    }

    /**
     * Test multiple invalid items in list fail validation.
     */
    @Test
    void testMultipleInvalidItems_FailsValidation() {
        // Arrange - Create items with quantity validation failures
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 0); // quantity too low
        CreateOrderItemRequest item2 = new CreateOrderItemRequest(2L, -1); // negative quantity
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1, item2));

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Invalid items should fail validation");
        assertTrue(violations.size() >= 2, "Should have violations for multiple items");
    }

    /**
     * Test valid order with multiple items passes validation.
     */
    @Test
    void testValidOrderWithMultipleItems_PassesValidation() {
        // Arrange
        CreateOrderItemRequest item1 = new CreateOrderItemRequest(1L, 5);
        CreateOrderItemRequest item2 = new CreateOrderItemRequest(2L, 3);
        CreateOrderItemRequest item3 = new CreateOrderItemRequest(3L, 10);
        CreateOrderRequest request = new CreateOrderRequest(1L, List.of(item1, item2, item3));

        // Act
        Set<ConstraintViolation<CreateOrderRequest>> violations = validator.validate(request);

        // Assert
        assertTrue(violations.isEmpty(), "Valid multi-item request should pass validation");
    }
}

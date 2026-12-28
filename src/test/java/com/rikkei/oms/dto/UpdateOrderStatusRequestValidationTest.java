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
 * Unit tests for UpdateOrderStatusRequest DTO validation.
 * Validates that Jakarta validation annotations properly validate status update requests.
 *
 * <p>Uses a plain Jakarta Validator built from
 * {@link Validation#buildDefaultValidatorFactory()} so these tests boot no Spring
 * ApplicationContext and need no database/Testcontainers wiring.
 *
 * Requirements: 3.1, 3.13, 5.14 (Prevent Invalid Status Values)
 */
class UpdateOrderStatusRequestValidationTest {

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
     * Test valid status value passes validation.
     * Validates Requirement 3.1: Valid status update
     */
    @Test
    void testValidStatus_PassesValidation() {
        // Arrange
        UpdateOrderStatusRequest request = new UpdateOrderStatusRequest("CONFIRMED");

        // Act
        Set<ConstraintViolation<UpdateOrderStatusRequest>> violations = validator.validate(request);

        // Assert
        assertTrue(violations.isEmpty(), "Valid status should pass validation");
    }

    /**
     * Test null status is rejected.
     * Validates that @NotBlank rejects null values
     */
    @Test
    void testNullStatus_FailsValidation() {
        // Arrange
        UpdateOrderStatusRequest request = new UpdateOrderStatusRequest(null);

        // Act
        Set<ConstraintViolation<UpdateOrderStatusRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Null status should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("status")),
                "Violation should be for status field");
    }

    /**
     * Test blank/empty status is rejected.
     * Validates that @NotBlank rejects empty strings
     */
    @Test
    void testBlankStatus_FailsValidation() {
        // Arrange
        UpdateOrderStatusRequest request = new UpdateOrderStatusRequest("   ");

        // Act
        Set<ConstraintViolation<UpdateOrderStatusRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Blank status should fail validation");
        assertTrue(violations.stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals("status")),
                "Violation should be for status field");
    }

    /**
     * Test empty string status is rejected.
     * Validates that @NotBlank rejects empty strings
     */
    @Test
    void testEmptyStatus_FailsValidation() {
        // Arrange
        UpdateOrderStatusRequest request = new UpdateOrderStatusRequest("");

        // Act
        Set<ConstraintViolation<UpdateOrderStatusRequest>> violations = validator.validate(request);

        // Assert
        assertFalse(violations.isEmpty(), "Empty status should fail validation");
    }

    /**
     * Test all valid order statuses pass validation.
     * Validates that all OrderStatus enum values are accepted
     */
    @Test
    void testAllValidStatuses_PassValidation() {
        // Arrange - Test all enum values
        String[] validStatuses = {"PENDING", "CONFIRMED", "SHIPPED", "DELIVERED", "CANCELLED"};

        for (String status : validStatuses) {
            // Act
            UpdateOrderStatusRequest request = new UpdateOrderStatusRequest(status);
            Set<ConstraintViolation<UpdateOrderStatusRequest>> violations = validator.validate(request);

            // Assert
            assertTrue(violations.isEmpty(), "Status '" + status + "' should pass validation");
        }
    }

    /**
     * Test various valid status strings pass validation.
     * Note: Business logic validation (enum values) is handled in service layer.
     * This test verifies DTO-level @NotBlank constraint only.
     */
    @Test
    void testNonBlankStatusPasses_RegardlessOfValue() {
        // Arrange - Use values that pass DTO validation but may fail business validation
        String[] nonBlankStatuses = {"PENDING", "X", "123", "arbitrary", "MixedCase"};

        for (String status : nonBlankStatuses) {
            // Act
            UpdateOrderStatusRequest request = new UpdateOrderStatusRequest(status);
            Set<ConstraintViolation<UpdateOrderStatusRequest>> violations = validator.validate(request);

            // Assert
            assertTrue(violations.isEmpty(), 
                "Non-blank status '" + status + "' should pass DTO validation");
        }
    }
}

package com.rikkei.oms.exception;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

public class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }


    /**
     * Test controller for exception handling verification
     */
    @RestController
    public static class TestController {

        @GetMapping("/test/response-status-exception")
        public void throwResponseStatusException() {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found");
        }

        @GetMapping("/test/entity-not-found")
        public void throwEntityNotFoundException() {
            throw new EntityNotFoundException("Customer not found with id: 123");
        }

        @GetMapping("/test/illegal-state")
        public void throwIllegalStateException() {
            throw new IllegalStateException("Insufficient stock available for product");
        }

        @GetMapping("/test/illegal-argument")
        public void throwIllegalArgumentException() {
            throw new IllegalArgumentException("Invalid status transition from PENDING to SHIPPED");
        }

        @PostMapping("/test/validation")
        public String handleValidation(@Valid @RequestBody TestRequest request) {
            return "OK";
        }

        public record TestRequest(
                @NotNull(message = "ID must not be null")
                Long id,

                @NotBlank(message = "Name must not be blank")
                String name,

                @NotEmpty(message = "Items list must not be empty")
                java.util.List<String> items,

                @NotNull(message = "Quantity must not be null")
                @Min(value = 1, message = "Quantity must be at least 1")
                Integer quantity
        ) {}
    }

    @Test
    public void testResponseStatusExceptionHandling() throws Exception {
        mockMvc.perform(get("/test/response-status-exception"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Resource not found"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testEntityNotFoundExceptionHandling() throws Exception {
        mockMvc.perform(get("/test/entity-not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Customer not found with id: 123"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testIllegalStateExceptionHandling() throws Exception {
        mockMvc.perform(get("/test/illegal-state"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Insufficient stock available for product"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testIllegalArgumentExceptionHandling() throws Exception {
        mockMvc.perform(get("/test/illegal-argument"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Invalid status transition from PENDING to SHIPPED"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testValidationErrorHandling_MissingRequiredField() throws Exception {
        String payload = """
                {
                    "name": "Test",
                    "items": ["item1"],
                    "quantity": 1
                }
                """;

        mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors").exists())
                .andExpect(jsonPath("$.errors.id").value("ID must not be null"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testValidationErrorHandling_BlankField() throws Exception {
        String payload = """
                {
                    "id": 1,
                    "name": "",
                    "items": ["item1"],
                    "quantity": 1
                }
                """;

        mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors").exists())
                .andExpect(jsonPath("$.errors.name").value("Name must not be blank"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testValidationErrorHandling_EmptyList() throws Exception {
        String payload = """
                {
                    "id": 1,
                    "name": "Test",
                    "items": [],
                    "quantity": 1
                }
                """;

        mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors").exists())
                .andExpect(jsonPath("$.errors.items").value("Items list must not be empty"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testValidationErrorHandling_InvalidQuantity() throws Exception {
        String payload = """
                {
                    "id": 1,
                    "name": "Test",
                    "items": ["item1"],
                    "quantity": 0
                }
                """;

        mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors").exists())
                .andExpect(jsonPath("$.errors.quantity").value("Quantity must be at least 1"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testValidationErrorHandling_MultipleErrors() throws Exception {
        String payload = """
                {
                    "name": "",
                    "items": [],
                    "quantity": -1
                }
                """;

        mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors").exists())
                .andExpect(jsonPath("$.errors.id").exists())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.items").exists())
                .andExpect(jsonPath("$.errors.quantity").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    public void testValidationSuccess() throws Exception {
        String payload = """
                {
                    "id": 1,
                    "name": "Test Product",
                    "items": ["item1", "item2"],
                    "quantity": 5
                }
                """;

        mockMvc.perform(post("/test/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk());
    }
}

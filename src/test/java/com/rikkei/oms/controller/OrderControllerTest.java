package com.rikkei.oms.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rikkei.oms.dto.CreateOrderItemRequest;
import com.rikkei.oms.dto.CreateOrderRequest;
import com.rikkei.oms.dto.OrderDetailsResponse;
import com.rikkei.oms.dto.OrderResponse;
import com.rikkei.oms.dto.UpdateOrderStatusRequest;
import com.rikkei.oms.dto.CustomerResponse;
import com.rikkei.oms.exception.EntityNotFoundException;
import com.rikkei.oms.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Unit tests for OrderController using @WebMvcTest.
 * 
 * This test class validates the OrderController REST endpoints against the API specification,
 * including request validation, response formatting, status codes, and error handling.
 * 
 * Uses MockMvc to test HTTP request/response handling and @MockBean to mock OrderService
 * for isolated controller testing without database or service layer dependencies.
 */
@WebMvcTest(OrderController.class)
@DisplayName("OrderController Tests")
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private OrderService orderService;

    private static final String API_BASE_URL = "/api/v1/orders";
    private static final String VALID_IDEMPOTENCY_KEY = "test-idempotency-key-12345";
    private static final Long TEST_ORDER_ID = 1L;
    private static final Long TEST_CUSTOMER_ID = 100L;

    @Nested
    @DisplayName("POST /api/v1/orders - Create Order Tests")
    class CreateOrderTests {

        private CreateOrderRequest validRequest;
        private OrderResponse mockOrderResponse;

        @BeforeEach
        void setUp() {
            // Setup valid request
            var item = new CreateOrderItemRequest(1L, 5);
            validRequest = new CreateOrderRequest(TEST_CUSTOMER_ID, List.of(item));

            // Setup mock response
            mockOrderResponse = new OrderResponse(
                    TEST_ORDER_ID,
                    TEST_CUSTOMER_ID,
                    "PENDING",
                    new BigDecimal("150.00"),
                    LocalDateTime.now(),
                    LocalDateTime.now()
            );
        }

        @Nested
        @DisplayName("Success Cases")
        class SuccessCases {

            @Test
            @DisplayName("Should create order with valid header and body, return 201 Created with Location header")
            void shouldCreateOrderSuccessfully() throws Exception {
                // Given
                when(orderService.createOrder(any(CreateOrderRequest.class), anyString()))
                        .thenReturn(mockOrderResponse);

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isCreated())
                        .andExpect(header().exists("Location"))
                        .andExpect(header().string("Location", containsString("/api/v1/orders/" + TEST_ORDER_ID)))
                        .andExpect(jsonPath("$.id").value(TEST_ORDER_ID.intValue()))
                        .andExpect(jsonPath("$.customerId").value(TEST_CUSTOMER_ID.intValue()))
                        .andExpect(jsonPath("$.status").value("PENDING"))
                        .andExpect(jsonPath("$.totalAmount").value(150.0));
                // Verify
                verify(orderService, times(1)).createOrder(any(CreateOrderRequest.class), eq(VALID_IDEMPOTENCY_KEY));
            }

            @Test
            @DisplayName("Should include correct fields in OrderResponse")
            void shouldIncludeCorrectFieldsInResponse() throws Exception {
                // Given
                when(orderService.createOrder(any(CreateOrderRequest.class), anyString()))
                        .thenReturn(mockOrderResponse);

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.id").exists())
                        .andExpect(jsonPath("$.customerId").exists())
                        .andExpect(jsonPath("$.status").exists())
                        .andExpect(jsonPath("$.totalAmount").exists())
                        .andExpect(jsonPath("$.createdAt").exists())
                        .andExpect(jsonPath("$.updatedAt").exists());
            }
        }

        @Nested
        @DisplayName("Header Validation - Missing/Invalid Idempotency-Key")
        class HeaderValidationTests {

            @Test
            @DisplayName("Should return 400 Bad Request when Idempotency-Key header is missing")
            void shouldReturnBadRequestWhenHeaderMissing() throws Exception {
                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isBadRequest());

                // Verify service was never called
                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return 400 Bad Request when Idempotency-Key is blank")
            void shouldReturnBadRequestWhenHeaderBlank() throws Exception {
                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isBadRequest());

                // Verify service was never called
                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return 400 Bad Request when Idempotency-Key exceeds 64 characters")
            void shouldReturnBadRequestWhenHeaderExceedsMax() throws Exception {
                // Given: 65 character key
                String longKey = "a".repeat(65);

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", longKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isBadRequest());

                // Verify service was never called
                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return ErrorResponse format with status 400 for header validation errors")
            void shouldReturnErrorResponseFormatForHeaderErrors() throws Exception {
                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.message").exists())
                        .andExpect(jsonPath("$.timestamp").exists());
            }
        }

        @Nested
        @DisplayName("Body Validation - Invalid Request Data")
        class BodyValidationTests {

            @Test
            @DisplayName("Should return 400 Bad Request when customerId is null")
            void shouldReturnBadRequestWhenCustomerIdNull() throws Exception {
                // Given: Request with null customerId
                var invalidRequest = new CreateOrderRequest(null, List.of(
                        new CreateOrderItemRequest(1L, 5)
                ));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest());

                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return 400 Bad Request when items list is empty")
            void shouldReturnBadRequestWhenItemsEmpty() throws Exception {
                // Given: Request with empty items list
                var invalidRequest = new CreateOrderRequest(TEST_CUSTOMER_ID, List.of());

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest());

                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return 400 Bad Request when productId is null")
            void shouldReturnBadRequestWhenProductIdNull() throws Exception {
                // Given: Request with null productId
                var invalidRequest = new CreateOrderRequest(TEST_CUSTOMER_ID, List.of(
                        new CreateOrderItemRequest(null, 5)
                ));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest());

                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return 400 Bad Request when quantity is 0")
            void shouldReturnBadRequestWhenQuantityZero() throws Exception {
                // Given: Request with zero quantity
                var invalidRequest = new CreateOrderRequest(TEST_CUSTOMER_ID, List.of(
                        new CreateOrderItemRequest(1L, 0)
                ));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest());

                verify(orderService, never()).createOrder(any(CreateOrderRequest.class), any());
            }

            @Test
            @DisplayName("Should return ValidationErrorResponse with errors map for body validation errors")
            void shouldReturnValidationErrorResponseForBodyErrors() throws Exception {
                // Given: Request with null customerId
                var invalidRequest = new CreateOrderRequest(null, List.of(
                        new CreateOrderItemRequest(1L, 5)
                ));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.errors").exists())
                        .andExpect(jsonPath("$.errors", hasKey("customerId")))
                        .andExpect(jsonPath("$.timestamp").exists());
            }

            @Test
            @DisplayName("Should include multiple field errors in ValidationErrorResponse")
            void shouldIncludeMultipleFieldErrors() throws Exception {
                // Given: Request with multiple validation errors
                var invalidRequest = new CreateOrderRequest(null, List.of(
                        new CreateOrderItemRequest(null, -1)
                ));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errors").exists());
            }
        }

        @Nested
        @DisplayName("Service Exception Handling")
        class ServiceExceptionTests {

            @Test
            @DisplayName("Should return 404 Not Found when customer not found")
            void shouldReturn404WhenCustomerNotFound() throws Exception {
                // Given
                when(orderService.createOrder(any(CreateOrderRequest.class), anyString()))
                        .thenThrow(new EntityNotFoundException("Không tìm thấy khách hàng"));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.status").value(404))
                        .andExpect(jsonPath("$.message").exists());
            }

            @Test
            @DisplayName("Should return 404 Not Found when product not found")
            void shouldReturn404WhenProductNotFound() throws Exception {
                // Given
                when(orderService.createOrder(any(CreateOrderRequest.class), anyString()))
                        .thenThrow(new EntityNotFoundException("Không tìm thấy sản phẩm"));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isNotFound());
            }

            @Test
            @DisplayName("Should return 400 Bad Request for IllegalStateException (insufficient stock)")
            void shouldReturn400ForInsufficientStock() throws Exception {
                // Given
                when(orderService.createOrder(any(CreateOrderRequest.class), anyString()))
                        .thenThrow(new IllegalStateException("Không đủ hàng trong kho"));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400));
            }

            @Test
            @DisplayName("Should return 409 Conflict for DataIntegrityViolationException")
            void shouldReturn409ForDataIntegrityViolation() throws Exception {
                // Given
                when(orderService.createOrder(any(CreateOrderRequest.class), anyString()))
                        .thenThrow(new DataIntegrityViolationException("Duplicate key"));

                // When & Then
                mockMvc.perform(post(API_BASE_URL)
                        .header("Idempotency-Key", VALID_IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.status").value(409));
            }
        }
    }

    @Nested
    @DisplayName("GET /api/v1/orders/{id} - Get Order Details Tests")
    class GetOrderDetailsTests {

        private OrderDetailsResponse mockOrderDetails;

        @BeforeEach
        void setUp() {
            var customer = new CustomerResponse(TEST_CUSTOMER_ID, "John Doe", "john@example.com", "0123456789");
            mockOrderDetails = new OrderDetailsResponse(
                    TEST_ORDER_ID,
                    TEST_CUSTOMER_ID,
                    "PENDING",
                    new BigDecimal("150.00"),
                    LocalDateTime.now(),
                    LocalDateTime.now(),
                    List.of(),
                    customer
            );
        }

        @Test
        @DisplayName("Should return 200 OK with OrderDetailsResponse for existing order")
        void shouldReturnOrderDetailsSuccessfully() throws Exception {
            // Given
            when(orderService.getOrderDetails(TEST_ORDER_ID))
                    .thenReturn(mockOrderDetails);

            // When & Then
            mockMvc.perform(get(API_BASE_URL + "/" + TEST_ORDER_ID)
                    .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(TEST_ORDER_ID.intValue()))
                    .andExpect(jsonPath("$.customerId").value(TEST_CUSTOMER_ID.intValue()))
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.customer").exists());

            verify(orderService, times(1)).getOrderDetails(TEST_ORDER_ID);
        }

        @Test
        @DisplayName("Should return 404 Not Found when order does not exist")
        void shouldReturn404WhenOrderNotFound() throws Exception {
            // Given
            when(orderService.getOrderDetails(999L))
                    .thenThrow(new EntityNotFoundException("Không tìm thấy đơn hàng ID: 999"));

            // When & Then
            mockMvc.perform(get(API_BASE_URL + "/999")
                    .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.message").exists());
        }

        @Test
        @DisplayName("Should include customer information in response")
        void shouldIncludeCustomerInformation() throws Exception {
            // Given
            when(orderService.getOrderDetails(TEST_ORDER_ID))
                    .thenReturn(mockOrderDetails);

            // When & Then
            mockMvc.perform(get(API_BASE_URL + "/" + TEST_ORDER_ID)
                    .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.customer.id").value(TEST_CUSTOMER_ID.intValue()))
                    .andExpect(jsonPath("$.customer.name").value("John Doe"))
                    .andExpect(jsonPath("$.customer.email").value("john@example.com"))
                    .andExpect(jsonPath("$.customer.phone").value("0123456789"));
        }

        @Test
        @DisplayName("Should include items list in response")
        void shouldIncludeItemsInResponse() throws Exception {
            // Given
            when(orderService.getOrderDetails(TEST_ORDER_ID))
                    .thenReturn(mockOrderDetails);

            // When & Then
            mockMvc.perform(get(API_BASE_URL + "/" + TEST_ORDER_ID)
                    .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isArray());
        }
    }

    @Nested
    @DisplayName("PUT /api/v1/orders/{id}/status - Update Order Status Tests")
    class UpdateOrderStatusTests {

        private OrderResponse mockUpdatedOrder;

        @BeforeEach
        void setUp() {
            mockUpdatedOrder = new OrderResponse(
                    TEST_ORDER_ID,
                    TEST_CUSTOMER_ID,
                    "CONFIRMED",
                    new BigDecimal("150.00"),
                    LocalDateTime.now(),
                    LocalDateTime.now()
            );
        }

        @Nested
        @DisplayName("Success Cases")
        class SuccessCases {

            @Test
            @DisplayName("Should return 200 OK with updated OrderResponse for valid status transition")
            void shouldUpdateOrderStatusSuccessfully() throws Exception {
                // Given
                var statusRequest = new UpdateOrderStatusRequest("CONFIRMED");
                when(orderService.updateOrderStatus(TEST_ORDER_ID, "CONFIRMED"))
                        .thenReturn(mockUpdatedOrder);

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.id").value(TEST_ORDER_ID.intValue()))
                        .andExpect(jsonPath("$.status").value("CONFIRMED"));

                verify(orderService, times(1)).updateOrderStatus(TEST_ORDER_ID, "CONFIRMED");
            }

            @Test
            @DisplayName("Should update order status from PENDING to CONFIRMED")
            void shouldUpdateFromPendingToConfirmed() throws Exception {
                // Given
                var statusRequest = new UpdateOrderStatusRequest("CONFIRMED");
                when(orderService.updateOrderStatus(TEST_ORDER_ID, "CONFIRMED"))
                        .thenReturn(mockUpdatedOrder);

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("CONFIRMED"));
            }

            @Test
            @DisplayName("Should update order status from PENDING to CANCELLED")
            void shouldUpdateFromPendingToCancelled() throws Exception {
                // Given
                var statusRequest = new UpdateOrderStatusRequest("CANCELLED");
                var cancelledResponse = new OrderResponse(
                        TEST_ORDER_ID,
                        TEST_CUSTOMER_ID,
                        "CANCELLED",
                        new BigDecimal("150.00"),
                        LocalDateTime.now(),
                        LocalDateTime.now()
                );
                when(orderService.updateOrderStatus(TEST_ORDER_ID, "CANCELLED"))
                        .thenReturn(cancelledResponse);

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("CANCELLED"));
            }
        }

        @Nested
        @DisplayName("Body Validation - Invalid Status")
        class BodyValidationTests {

            @Test
            @DisplayName("Should return 400 Bad Request when status is empty")
            void shouldReturnBadRequestWhenStatusEmpty() throws Exception {
                // Given: Request with empty status
                var invalidRequest = new UpdateOrderStatusRequest("");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.errors").exists());

                verify(orderService, never()).updateOrderStatus(any(), anyString());
            }

            @Test
            @DisplayName("Should return 400 Bad Request when status is blank")
            void shouldReturnBadRequestWhenStatusBlank() throws Exception {
                // Given: Request with blank status
                var invalidRequest = new UpdateOrderStatusRequest("   ");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errors", hasKey("status")));

                verify(orderService, never()).updateOrderStatus(any(), anyString());
            }

            @Test
            @DisplayName("Should return ValidationErrorResponse with status 400 for blank status")
            void shouldReturnValidationErrorResponseForBlankStatus() throws Exception {
                // Given
                var invalidRequest = new UpdateOrderStatusRequest("   ");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.timestamp").exists());
            }
        }

        @Nested
        @DisplayName("Service Exception Handling")
        class ServiceExceptionTests {

            @Test
            @DisplayName("Should return 404 Not Found when order does not exist")
            void shouldReturn404WhenOrderNotFound() throws Exception {
                // Given
                when(orderService.updateOrderStatus(999L, "CONFIRMED"))
                        .thenThrow(new EntityNotFoundException("Không tìm thấy đơn hàng ID: 999"));

                var statusRequest = new UpdateOrderStatusRequest("CONFIRMED");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/999/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.status").value(404));
            }

            @Test
            @DisplayName("Should return 400 Bad Request for invalid status value")
            void shouldReturn400ForInvalidStatus() throws Exception {
                // Given
                when(orderService.updateOrderStatus(TEST_ORDER_ID, "INVALID_STATUS"))
                        .thenThrow(new IllegalArgumentException("Trạng thái không hợp lệ: INVALID_STATUS"));

                var statusRequest = new UpdateOrderStatusRequest("INVALID_STATUS");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400));
            }

            @Test
            @DisplayName("Should return 400 Bad Request for invalid state transition")
            void shouldReturn400ForInvalidTransition() throws Exception {
                // Given
                when(orderService.updateOrderStatus(TEST_ORDER_ID, "PENDING"))
                        .thenThrow(new IllegalStateException("Không thể chuyển từ CANCELLED thành PENDING"));

                var statusRequest = new UpdateOrderStatusRequest("PENDING");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.message").exists());
            }

            @Test
            @DisplayName("Should return 400 Bad Request for self-transition")
            void shouldReturn400ForSelfTransition() throws Exception {
                // Given
                when(orderService.updateOrderStatus(TEST_ORDER_ID, "CONFIRMED"))
                        .thenThrow(new IllegalStateException("Trạng thái mới phải khác trạng thái hiện tại"));

                var statusRequest = new UpdateOrderStatusRequest("CONFIRMED");

                // When & Then
                mockMvc.perform(put(API_BASE_URL + "/" + TEST_ORDER_ID + "/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(statusRequest)))
                        .andExpect(status().isBadRequest());
            }
        }
    }
}

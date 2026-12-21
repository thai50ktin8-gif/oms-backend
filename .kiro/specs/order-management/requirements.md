# Requirements Document

## Introduction

The Order Management feature enables customers to create and manage orders within the OMS (Order Management System) backend. This feature encompasses three primary functions: creating new orders, retrieving order details, and managing order lifecycle through status transitions. The system must ensure data consistency through comprehensive validation, proper inventory management, and enforced state transitions.

All validation failures and error conditions SHALL return a descriptive error response indicating the reason for rejection (e.g., resource not found, insufficient stock, invalid status transition, etc.).

**Feature Name**: Order Management System

## Glossary

| Term | Definition |
|------|-----------|
| **Order** | A transaction record representing a customer's purchase request containing multiple order items |
| **Order Item** | An individual line item in an order, containing product reference, quantity, and unit price at order creation time |
| **Order Status** | The current state of an order in its lifecycle (PENDING, CONFIRMED, SHIPPED, DELIVERED, CANCELLED) |
| **Unit Price** | The price of a product captured and stored at the moment an order is created |
| **Stock Quantity** | The available inventory count for a product |
| **Total Amount** | The sum of (unit price × quantity) for all order items in an order |
| **Stock Deduction** | The process of reducing stock quantity when an order is successfully created |
| **Stock Restoration** | The process of increasing stock quantity when an order is cancelled |

## Requirements

### Requirement 1: Create Order

**User Story**: As a customer, I want to create an order by providing my customer ID and a list of items (product ID and quantity) so that I can purchase products from the OMS system.

#### Acceptance Criteria

1.1 **Customer Validation**  
THE system SHALL reject order creation IF the customerId does not exist in the system.

1.2 **Product Existence Validation**  
THE system SHALL reject order creation IF any productId in the items list does not exist in the system.

1.3 **Stock Availability for Single Product**  
THE system SHALL reject order creation IF the requested quantity for any product exceeds the available stock quantity for that product at order creation time.

1.4 **Stock Availability for All Products**  
THE system SHALL reject order creation IF the system cannot reserve sufficient stock for all products in a single atomic operation.

1.5 **Successful Order Creation**  
WHEN a customer submits a valid order request with all validations passed, THE system SHALL create a new order with status PENDING.

1.6 **Unit Price Capture**  
WHEN an order is created, THE system SHALL capture and store the current unit price for each product at the moment of order creation.

1.7 **Total Amount Calculation**  
WHEN an order is created, THE system SHALL calculate the total order amount as the sum of (unit price × quantity) for all order items.

1.8 **Stock Deduction**  
WHEN an order is successfully created, THE system SHALL deduct the ordered quantity from the stock quantity for each product.

1.9 **Atomic Stock Deduction**  
THE system SHALL ensure that stock deduction for all products in an order is atomic—either all products' stock is deducted or none are deducted.

1.10 **Empty Items List Rejection**  
THE system SHALL reject order creation IF the items list is empty.

1.11 **Invalid Quantity Rejection**  
THE system SHALL reject order creation IF any item quantity is less than or equal to zero.

1.12 **Duplicate Product IDs Rejection**  
THE system SHALL reject order creation IF the items list contains duplicate productId entries.

1.13 **Null/Missing Field Rejection**  
THE system SHALL reject order creation IF customerId or items list is null or missing.

### Requirement 2: Get Order Details

**User Story**: As a user, I want to retrieve the details of a specific order by order ID so that I can view the order information, customer details, purchased products, and total cost.

#### Acceptance Criteria

2.1 **Order Not Found**  
IF the orderId does not exist, THE system SHALL respond with a not-found error indicating the order does not exist.

2.2 **Return Order Information**  
WHEN an orderId is provided and the order exists, THE system SHALL return the order ID, order status, and order creation timestamp.

2.3 **Return Customer Information**  
WHEN an orderId is provided and the order exists, THE system SHALL return the associated customer information including customer ID, name, and email.

2.4 **Return Order Items with Unit Prices**  
WHEN an orderId is provided and the order exists, THE system SHALL return all order items including product ID, product name, ordered quantity, and unit price at the time of purchase.

2.5 **Return Total Amount**  
WHEN an orderId is provided and the order exists, THE system SHALL return the total order amount.

2.6 **Consistent Data Retrieval**  
THE system SHALL ensure that all returned data reflects the state of the order at the time of retrieval without modifications during the retrieval process.

### Requirement 3: Update Order Status

**User Story**: As an order administrator, I want to update the status of an order through its lifecycle so that I can track order progress from creation through delivery, with the ability to cancel orders when necessary.

#### Acceptance Criteria

3.1 **Order Not Found on Status Update**  
IF the orderId does not exist, THE system SHALL respond with a not-found error when attempting to update status.

3.2 **Valid Status Transition: PENDING to CONFIRMED**  
WHEN an order is in PENDING status and status update to CONFIRMED is requested, THE system SHALL allow this transition.

3.3 **Valid Status Transition: CONFIRMED to SHIPPED**  
WHEN an order is in CONFIRMED status and status update to SHIPPED is requested, THE system SHALL allow this transition.

3.4 **Valid Status Transition: SHIPPED to DELIVERED**  
WHEN an order is in SHIPPED status and status update to DELIVERED is requested, THE system SHALL allow this transition.

3.5 **Valid Status Transition: PENDING to CANCELLED**  
WHEN an order is in PENDING status and status update to CANCELLED is requested, THE system SHALL allow this transition.

3.6 **Valid Status Transition: CONFIRMED to CANCELLED**  
WHEN an order is in CONFIRMED status and status update to CANCELLED is requested, THE system SHALL allow this transition.

3.7 **Invalid Transition from SHIPPED**  
IF an order is in SHIPPED status and a status update is requested to any status other than DELIVERED, THE system SHALL reject the transition.

3.8 **Invalid Transition from DELIVERED**  
IF an order is in DELIVERED status and any status update is requested, THE system SHALL reject the transition because the order is in a terminal state.

3.9 **Prevent Cancellation of Shipped Orders**  
IF an order is in SHIPPED status and cancellation is requested, THE system SHALL reject the cancellation operation.

3.10 **Prevent Cancellation of Delivered Orders**  
IF an order is in DELIVERED status and cancellation is requested, THE system SHALL reject the cancellation operation.

3.11 **Prevent Any Transition from Cancelled Status**  
IF an order is in CANCELLED status and any status update is requested, THE system SHALL reject the transition because the order is in a terminal state.

3.12 **Stock Restoration on Cancellation**  
WHEN an order is successfully transitioned to CANCELLED status from PENDING or CONFIRMED, THE system SHALL restore the stock quantity for each product by the quantity that was ordered.

3.13 **Atomic Stock Restoration**  
THE system SHALL ensure that stock restoration for all products in a cancelled order is atomic—either all products' stock is restored or none are restored.

3.14 **Prevent Invalid Status Values**  
THE system SHALL reject any status update request IF the target status value is not one of: PENDING, CONFIRMED, SHIPPED, DELIVERED, or CANCELLED.

3.15 **Prevent Self-Transition**  
THE system SHALL reject a status update IF the requested status is identical to the current order status.

3.16 **Return Updated Order After Status Change**  
WHEN a status update is successfully completed, THE system SHALL return the updated order information including the new status and update timestamp.

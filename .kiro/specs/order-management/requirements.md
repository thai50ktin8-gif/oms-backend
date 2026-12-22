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
| **Idempotency-Key** | A unique identifier (max 64 characters) provided by the client in the request header to prevent duplicate order processing |
| **Idempotent Request** | A request with a duplicate Idempotency-Key that has already been successfully processed; the system returns the original response without re-processing |
| **Pessimistic Locking** | A database locking mechanism (SELECT ... FOR UPDATE) that acquires exclusive locks on product records to prevent concurrent stock inconsistencies |
| **Deadlock Prevention** | Ordering acquisition of multiple locks by productId in ascending order to avoid circular wait conditions |
| **Flyway** | A database migration tool that manages schema versioning through numbered SQL scripts (V1, V2, V3, etc.) |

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

### Requirement 2: Idempotency for Order Creation

**User Story**: As a service consumer, I want the order creation endpoint to be idempotent so that retrying failed requests due to network timeouts does not result in duplicate orders or multiple stock deductions.

#### Acceptance Criteria

2.1 **Idempotency-Key Header Requirement**  
THE system SHALL require the POST /api/v1/orders endpoint to accept an Idempotency-Key header with a maximum length of 64 characters.

2.2 **Idempotency-Key Validation Format**  
THE system SHALL reject order creation IF the Idempotency-Key header is missing or exceeds 64 characters in length.

2.3 **Store Idempotency-Key with Successful Order**  
WHEN an order is successfully created, THE system SHALL store the Idempotency-Key in the orders table with a unique constraint to prevent duplicate keys.

2.4 **Idempotent Response for Duplicate Key**  
WHEN a request is received with a duplicate Idempotency-Key that was previously processed successfully, THE system SHALL return the original order response (HTTP 200 or 201) without creating a new order or deducting stock again.

2.5 **No Stock Deduction on Idempotent Retry**  
WHEN an order is retrieved from cache (duplicate Idempotency-Key), THE system SHALL NOT deduct stock quantity a second time.

2.6 **Database Constraint for Idempotency**  
THE system database schema (via Flyway migration) SHALL enforce a UNIQUE constraint on the orders.idempotency_key column to prevent duplicate key insertion.

### Requirement 3: Pessimistic Locking for Concurrency Control

**User Story**: As a system operator, I want the order management system to use database-level locking to prevent race conditions, negative stock, and deadlocks during concurrent order creation and cancellation operations.

#### Acceptance Criteria

3.1 **Pessimistic Lock Acquisition on Stock Check**  
WHEN creating an order or cancelling an order, THE system SHALL acquire an exclusive lock on product records using SELECT ... FOR UPDATE within a database transaction.

3.2 **Sorted Lock Acquisition to Prevent Deadlock**  
THE system SHALL acquire locks on multiple product records in ascending order by productId to prevent circular wait conditions and deadlocks.

3.3 **Lock During Stock Validation**  
WHEN validating stock availability for order creation, THE system SHALL hold the lock on all products until stock deduction is completed atomically.

3.4 **Lock During Stock Restoration**  
WHEN cancelling an order and restoring stock, THE system SHALL hold locks on all associated product records until stock restoration is completed atomically.

3.5 **Lock Release After Transaction**  
THE system SHALL automatically release all acquired locks upon transaction completion (commit or rollback).

3.6 **Prevent Overselling Under Concurrency**  
THE system SHALL guarantee that even under concurrent requests, no product's stock quantity can go negative and no order can exceed available stock at any point in time.

3.7 **Prevent Negative Stock Constraint**  
THE system database schema (via Flyway migration) SHALL enforce a CHECK constraint: (stock_quantity >= 0) on the products table to prevent any database-level negative stock insertion.

### Requirement 4: Get Order Details

**User Story**: As a user, I want to retrieve the details of a specific order by order ID so that I can view the order information, customer details, purchased products, and total cost.

#### Acceptance Criteria

4.1 **Order Not Found**  
IF the orderId does not exist, THE system SHALL respond with a not-found error indicating the order does not exist.

4.2 **Return Order Information**  
WHEN an orderId is provided and the order exists, THE system SHALL return the order ID, order status, and order creation timestamp.

4.3 **Return Customer Information**  
WHEN an orderId is provided and the order exists, THE system SHALL return the associated customer information including customer ID, name, and email.

4.4 **Return Order Items with Unit Prices**  
WHEN an orderId is provided and the order exists, THE system SHALL return all order items including product ID, product name, ordered quantity, and unit price at the time of purchase.

4.5 **Return Total Amount**  
WHEN an orderId is provided and the order exists, THE system SHALL return the total order amount.

4.6 **Consistent Data Retrieval**  
THE system SHALL ensure that all returned data reflects the state of the order at the time of retrieval without modifications during the retrieval process.

### Requirement 5: Update Order Status

**User Story**: As an order administrator, I want to update the status of an order through its lifecycle so that I can track order progress from creation through delivery, with the ability to cancel orders when necessary.

#### Acceptance Criteria

5.1 **Order Not Found on Status Update**  
IF the orderId does not exist, THE system SHALL respond with a not-found error when attempting to update status.

5.2 **Valid Status Transition: PENDING to CONFIRMED**  
WHEN an order is in PENDING status and status update to CONFIRMED is requested, THE system SHALL allow this transition.

5.3 **Valid Status Transition: CONFIRMED to SHIPPED**  
WHEN an order is in CONFIRMED status and status update to SHIPPED is requested, THE system SHALL allow this transition.

5.4 **Valid Status Transition: SHIPPED to DELIVERED**  
WHEN an order is in SHIPPED status and status update to DELIVERED is requested, THE system SHALL allow this transition.

5.5 **Valid Status Transition: PENDING to CANCELLED**  
WHEN an order is in PENDING status and status update to CANCELLED is requested, THE system SHALL allow this transition.

5.6 **Valid Status Transition: CONFIRMED to CANCELLED**  
WHEN an order is in CONFIRMED status and status update to CANCELLED is requested, THE system SHALL allow this transition.

5.7 **Invalid Transition from SHIPPED**  
IF an order is in SHIPPED status and a status update is requested to any status other than DELIVERED, THE system SHALL reject the transition.

5.8 **Invalid Transition from DELIVERED**  
IF an order is in DELIVERED status and any status update is requested, THE system SHALL reject the transition because the order is in a terminal state.

5.9 **Prevent Cancellation of Shipped Orders**  
IF an order is in SHIPPED status and cancellation is requested, THE system SHALL reject the cancellation operation.

5.10 **Prevent Cancellation of Delivered Orders**  
IF an order is in DELIVERED status and cancellation is requested, THE system SHALL reject the cancellation operation.

5.11 **Prevent Any Transition from Cancelled Status**  
IF an order is in CANCELLED status and any status update is requested, THE system SHALL reject the transition because the order is in a terminal state.

5.12 **Stock Restoration on Cancellation**  
WHEN an order is successfully transitioned to CANCELLED status from PENDING or CONFIRMED, THE system SHALL restore the stock quantity for each product by the quantity that was ordered.

5.13 **Atomic Stock Restoration**  
THE system SHALL ensure that stock restoration for all products in a cancelled order is atomic—either all products' stock is restored or none are restored.

5.14 **Prevent Invalid Status Values**  
THE system SHALL reject any status update request IF the target status value is not one of: PENDING, CONFIRMED, SHIPPED, DELIVERED, or CANCELLED.

5.15 **Prevent Self-Transition**  
THE system SHALL reject a status update IF the requested status is identical to the current order status.

5.16 **Return Updated Order After Status Change**  
WHEN a status update is successfully completed, THE system SHALL return the updated order information including the new status and update timestamp.

### Requirement 6: Database Schema Management with Flyway

**User Story**: As a database administrator, I want the system to manage database schema versioning through Flyway migrations so that schema changes are tracked, versioned, and reproducible across environments.

#### Acceptance Criteria

6.1 **Flyway Migration Versioning**  
THE system SHALL manage database schema using Flyway with numbered migration files (V1, V2, V3, etc.) located in src/main/resources/db/migration/.

6.2 **Idempotency-Key Column in Orders Table**  
WHEN creating migrations, THE system SHALL ensure the orders table includes an idempotency_key column of type VARCHAR(64) with a UNIQUE constraint (via V2 or later migration).

6.3 **Stock Quantity Non-Negative Constraint**  
WHEN creating migrations, THE system SHALL ensure the products table includes a CHECK constraint enforcing (stock_quantity >= 0) (via V1 or later migration).

6.4 **Foreign Key Constraints**  
THE system SHALL maintain proper foreign key constraints between orders/order_items and their parent entities (customers, products) through Flyway migrations.

6.5 **Index Definitions for Performance**  
THE system SHALL define appropriate database indexes on frequently queried columns (e.g., orders.idempotency_key, orders.customerId) through Flyway migrations to optimize query performance.

6.6 **Migration Naming Convention**  
THE system SHALL follow the convention VN__Description.sql for Flyway migration files, where N is an incrementing integer.

6.7 **Atomic Schema Changes**  
WHEN migrations are applied, THE system SHALL ensure each migration script is executed atomically; if any migration fails, the database transaction is rolled back to the previous successful migration state.


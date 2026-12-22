-- V3: Add idempotency key column to orders and stock constraints to products

-- Add idempotency_key column to orders table
ALTER TABLE orders
ADD COLUMN idempotency_key VARCHAR(64) UNIQUE NOT NULL;

-- Create UNIQUE index for fast lookups on idempotency_key
CREATE UNIQUE INDEX idx_orders_idempotency_key ON orders(idempotency_key);

-- Add CHECK constraint for non-negative stock quantity on products
ALTER TABLE products
ADD CONSTRAINT chk_products_stock_quantity CHECK (stock_quantity >= 0);

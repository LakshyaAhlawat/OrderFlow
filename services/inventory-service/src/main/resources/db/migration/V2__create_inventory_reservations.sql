ALTER TABLE inventory ADD CONSTRAINT inventory_total_stock_limit
    CHECK (available_quantity::bigint + reserved_quantity::bigint <= 2147483647);

CREATE TABLE inventory_reservations (
    order_id BIGINT PRIMARY KEY CHECK (order_id > 0),
    product_id VARCHAR(100) NOT NULL REFERENCES inventory(product_id) ON DELETE RESTRICT,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    status VARCHAR(30) NOT NULL CHECK (status IN ('RESERVED', 'RELEASED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX inventory_reservations_product_id_idx ON inventory_reservations (product_id);

-- BUY & SELL: a cashier sells something the shop does not hold (or has run out of) by buying it next door first.
-- The item need not be registered: a hidden product (outside_item, inactive) is kept per item name so the sale shows up in
-- sales history and reports like any other; the purchase is received and sold in the same checkout, so cost of goods and
-- profit are right. What is still owed to the other shop is a "supplier credit" in My Credits & Loans.
ALTER TABLE products ADD COLUMN outside_item BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_products_outside_name ON products (LOWER(name)) WHERE outside_item;

-- Which part of a sale line was bought outside, and from whom (for the "Bought outside" note in sales history).
ALTER TABLE sale_items ADD COLUMN outside_quantity INTEGER NOT NULL DEFAULT 0 CHECK (outside_quantity >= 0);
ALTER TABLE sale_items ADD COLUMN outside_seller VARCHAR(200);

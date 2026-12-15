-- WAREHOUSE APPROVAL: a received / given-out request no longer moves stock when the operator records it.
--   RECEIVE: stock is added only when the admin approves the request.
--   ISSUE:   the admin approves it, then settles it into sales (price, customer, payment); stock leaves the shelf
--            only as each sale is made. Pending and rejected requests never touch stock.
-- Every entry that already exists was applied the old way (stock moved at once), so it is APPROVED.
ALTER TABLE warehouse_entries ADD COLUMN status VARCHAR(10) NOT NULL DEFAULT 'APPROVED'
    CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'));
ALTER TABLE warehouse_entries ALTER COLUMN status DROP DEFAULT;
ALTER TABLE warehouse_entries ADD COLUMN reviewed_by UUID REFERENCES app_users (id);
ALTER TABLE warehouse_entries ADD COLUMN reviewed_at TIMESTAMPTZ;

DROP INDEX idx_warehouse_entries_open;
CREATE INDEX idx_warehouse_entries_open ON warehouse_entries (branch_id)
    WHERE entry_type = 'ISSUE' AND status = 'APPROVED' AND unsettled_quantity > 0;

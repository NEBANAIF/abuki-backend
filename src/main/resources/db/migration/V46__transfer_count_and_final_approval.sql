-- TRANSFERS: request -> supplying branch approves -> receiving branch counts -> admin gives the final approval.
-- Stock moves ONLY at the final approval: the counted units leave the supplying branch (first-in-first-out, at their
-- real cost) and arrive at the requesting branch; any units missing on the count are written off as lost at the source.
ALTER TABLE stock_transfers DROP CONSTRAINT stock_transfers_status_check;
ALTER TABLE stock_transfers ADD CONSTRAINT stock_transfers_status_check CHECK (status IN
    ('PENDING', 'APPROVED', 'COUNTED', 'IN_TRANSIT', 'RECEIVED', 'REJECTED', 'CANCELLED'));

ALTER TABLE stock_transfers ADD COLUMN counted_by UUID REFERENCES app_users (id);
ALTER TABLE stock_transfers ADD COLUMN counted_at TIMESTAMPTZ;
ALTER TABLE stock_transfers ADD COLUMN count_note VARCHAR(400);
ALTER TABLE stock_transfers ADD COLUMN sent_back_reason VARCHAR(500);

-- What the receiving branch counted per product (never more than was sent).
ALTER TABLE stock_transfer_items ADD COLUMN counted_quantity INTEGER CHECK (counted_quantity >= 0);

-- The new switch: the Super Admin has it; give it to other roles on the Roles & Permissions page.
INSERT INTO access_role_permissions (access_role_id, permission)
SELECT r.id, p.permission
FROM access_roles r
JOIN (VALUES ('SUPER_ADMIN', 'TRANSFER_FINAL_APPROVE')) AS p (base_role, permission) ON p.base_role = r.base_role
WHERE r.system_role
ON CONFLICT DO NOTHING;

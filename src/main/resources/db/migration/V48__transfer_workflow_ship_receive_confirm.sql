-- BRANCH-TO-BRANCH TRANSFER WORKFLOW
--   REQUESTED  Branch B asks Branch A for stock                       (no stock moves)
--   SHIPPED    Branch A records what it shipped                       (stock leaves A: TRANSFER_OUT)
--   RECEIVED   Branch B records what it actually received/counted    (stock arrives at B: TRANSFER_IN; discrepancy kept)
--   SENDER_CONFIRMED  Branch A reviews the received quantity and discrepancy and confirms
--   COMPLETED  An admin approves; the transfer is locked for good
-- A transfer can also be REJECTED (by A) or CANCELLED (by B) while it is still only REQUESTED.

-- ---- statuses (existing rows are carried over to what they mean now)
ALTER TABLE stock_transfers DROP CONSTRAINT stock_transfers_status_check;
-- never shipped, so no stock has moved: they go back to waiting for Branch A to ship
UPDATE stock_transfers SET status = 'REQUESTED' WHERE status IN ('PENDING', 'APPROVED', 'COUNTED');
-- the old flow had already taken the stock out of the source at dispatch
UPDATE stock_transfers SET status = 'SHIPPED' WHERE status = 'IN_TRANSIT';
-- the old flow ended here: everything done
UPDATE stock_transfers SET status = 'COMPLETED' WHERE status = 'RECEIVED';
ALTER TABLE stock_transfers ADD CONSTRAINT stock_transfers_status_check CHECK (status IN
    ('REQUESTED', 'SHIPPED', 'RECEIVED', 'SENDER_CONFIRMED', 'COMPLETED', 'REJECTED', 'CANCELLED'));
ALTER TABLE stock_transfers ALTER COLUMN status SET DEFAULT 'REQUESTED';

-- ---- who / when / notes for each step
ALTER TABLE stock_transfers RENAME COLUMN dispatched_at TO shipped_at;
ALTER TABLE stock_transfers ADD COLUMN shipped_by UUID REFERENCES app_users (id);
ALTER TABLE stock_transfers ADD COLUMN ship_note VARCHAR(400);
ALTER TABLE stock_transfers RENAME COLUMN count_note TO receive_note;
ALTER TABLE stock_transfers ADD COLUMN sender_confirmed_by UUID REFERENCES app_users (id);
ALTER TABLE stock_transfers ADD COLUMN sender_confirmed_at TIMESTAMPTZ;
ALTER TABLE stock_transfers ADD COLUMN confirm_note VARCHAR(400);
ALTER TABLE stock_transfers ADD COLUMN completed_by UUID REFERENCES app_users (id);
ALTER TABLE stock_transfers ADD COLUMN completed_at TIMESTAMPTZ;
ALTER TABLE stock_transfers ADD COLUMN complete_note VARCHAR(400);
ALTER TABLE stock_transfers DROP COLUMN counted_by;
ALTER TABLE stock_transfers DROP COLUMN counted_at;
ALTER TABLE stock_transfers DROP COLUMN sent_back_reason;

-- ---- quantities per product: requested (quantity) / shipped / received, and the discrepancy kept for audit
ALTER TABLE stock_transfer_items RENAME COLUMN counted_quantity TO received_quantity;
ALTER TABLE stock_transfer_items ADD COLUMN shipped_quantity INTEGER CHECK (shipped_quantity >= 0);
ALTER TABLE stock_transfer_items ADD COLUMN discrepancy_quantity INTEGER CHECK (discrepancy_quantity >= 0);
-- the old flow's dispatch took exactly the requested quantity, and its receive added it all
UPDATE stock_transfer_items i SET shipped_quantity = i.quantity
  FROM stock_transfers t WHERE i.transfer_id = t.id AND t.status IN ('SHIPPED', 'COMPLETED');
UPDATE stock_transfer_items i SET received_quantity = i.quantity, discrepancy_quantity = 0
  FROM stock_transfers t WHERE i.transfer_id = t.id AND t.status = 'COMPLETED';
UPDATE stock_transfer_items i SET received_quantity = NULL
  FROM stock_transfers t WHERE i.transfer_id = t.id AND t.status = 'REQUESTED';

-- ---- a COMPLETED transfer is locked: no update or delete of it, its items or what was allocated, ever
CREATE FUNCTION forbid_change_of_completed_transfer() RETURNS trigger AS $$
BEGIN
    IF TG_TABLE_NAME = 'stock_transfers' THEN
        IF OLD.status = 'COMPLETED' THEN
            RAISE EXCEPTION 'Transfer % is COMPLETED and locked', OLD.transfer_number;
        END IF;
    ELSIF TG_TABLE_NAME = 'stock_transfer_items' THEN
        IF EXISTS (SELECT 1 FROM stock_transfers t WHERE t.id = OLD.transfer_id AND t.status = 'COMPLETED') THEN
            RAISE EXCEPTION 'A COMPLETED transfer is locked';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_lock_completed_transfer BEFORE UPDATE OR DELETE ON stock_transfers
    FOR EACH ROW EXECUTE FUNCTION forbid_change_of_completed_transfer();
CREATE TRIGGER trg_lock_completed_transfer_items BEFORE UPDATE OR DELETE ON stock_transfer_items
    FOR EACH ROW EXECUTE FUNCTION forbid_change_of_completed_transfer();

-- ---- permissions: renamed to what each one now does, and two new ones
UPDATE access_role_permissions SET permission = 'TRANSFER_REQUEST' WHERE permission = 'TRANSFER_CREATE';
UPDATE access_role_permissions SET permission = 'TRANSFER_SHIP' WHERE permission = 'TRANSFER_APPROVE';
UPDATE access_role_permissions SET permission = 'TRANSFER_ADMIN_APPROVE' WHERE permission = 'TRANSFER_FINAL_APPROVE';
-- whoever shipped (the supplying branch) also confirms receipt
INSERT INTO access_role_permissions (access_role_id, permission)
SELECT DISTINCT access_role_id, 'TRANSFER_CONFIRM' FROM access_role_permissions WHERE permission = 'TRANSFER_SHIP'
ON CONFLICT DO NOTHING;
-- anyone who could already work with transfers can still see them
INSERT INTO access_role_permissions (access_role_id, permission)
SELECT DISTINCT access_role_id, 'TRANSFER_VIEW' FROM access_role_permissions
WHERE permission IN ('TRANSFER_REQUEST', 'TRANSFER_SHIP', 'TRANSFER_RECEIVE', 'TRANSFER_ADMIN_APPROVE')
ON CONFLICT DO NOTHING;
INSERT INTO access_role_permissions (access_role_id, permission)
SELECT r.id, p.permission
FROM access_roles r
JOIN (VALUES ('SUPER_ADMIN', 'TRANSFER_ADMIN_APPROVE'), ('SUPER_ADMIN', 'TRANSFER_CONFIRM'), ('SUPER_ADMIN', 'TRANSFER_VIEW'),
             ('SUPER_ADMIN', 'TRANSFER_REQUEST'), ('SUPER_ADMIN', 'TRANSFER_SHIP'), ('SUPER_ADMIN', 'TRANSFER_RECEIVE'))
     AS p (base_role, permission) ON p.base_role = r.base_role
WHERE r.system_role
ON CONFLICT DO NOTHING;

-- ---- notifications that go to named people (people holding a permission in a branch, plus the admins)
-- A notification with recipients is shown only to them (wherever they work); one without is shown to the whole branch as before.
CREATE TABLE notification_recipients (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    notification_id  UUID        NOT NULL REFERENCES notifications (id) ON DELETE CASCADE,
    user_id          UUID        NOT NULL REFERENCES app_users (id),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    version          BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uk_notification_recipient UNIQUE (notification_id, user_id)
);
CREATE INDEX idx_notification_recipients_user ON notification_recipients (user_id);

-- Past-dated sales: remember WHEN a sale was really entered (recorded_at) next to the day it is dated on (created_at),
-- and whether a sale entered with a past date has been approved yet. date_approval stays empty for ordinary sales.
ALTER TABLE sales ADD COLUMN recorded_at TIMESTAMPTZ;
ALTER TABLE sales ADD COLUMN date_approval VARCHAR(10) CHECK (date_approval IN ('PENDING', 'APPROVED'));
UPDATE sales SET recorded_at = created_at;

-- a new kind of notification: a past-dated sale that waits for approval
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_type_check
    CHECK (type IN ('SALE_COMPLETED', 'SALE_VOIDED', 'STOCK_CHANGE', 'SALE_BACKDATED'));

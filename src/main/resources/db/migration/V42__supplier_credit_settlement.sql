-- SUPPLIER CREDIT SETTLEMENT: one workflow for what the business owes a neighbouring shop.
--   * Buy & Sell records what was bought on credit as items of the credit (what, how many, at what cost).
--   * My Credits & Loans settles it with money, or by giving the supplier products (same product / a different one).
-- Every settlement is a row of debt_payments, so each one stays linked to its original credit.

-- The products behind a credit (filled by Buy & Sell). Lets "exchange the same product" know what is owed in goods.
CREATE TABLE debt_items (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    debt_id     UUID           NOT NULL REFERENCES debts (id),
    product_id  UUID           NOT NULL REFERENCES products (id),
    quantity    INTEGER        NOT NULL CHECK (quantity > 0),
    unit_cost   NUMERIC(14, 2) NOT NULL CHECK (unit_cost >= 0),
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version     BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX idx_debt_items_debt ON debt_items (debt_id);

-- A settlement is MONEY (as before) or an EXCHANGE of products.
--   amount        = everything credited against the credit (money paid + value of goods applied)
--   goods_value   = total agreed value of the goods given; cash_received = the part above what was still owed (paid back to us)
--   goods_cost    = what those goods cost us (batch cost) - the difference to goods_value is a gain / loss for the profit figures
ALTER TABLE debt_payments ADD COLUMN settlement_type VARCHAR(20) NOT NULL DEFAULT 'MONEY'
    CHECK (settlement_type IN ('MONEY', 'EXCHANGE_SAME', 'EXCHANGE_DIFFERENT'));
ALTER TABLE debt_payments ADD COLUMN goods_value NUMERIC(14, 2) NOT NULL DEFAULT 0 CHECK (goods_value >= 0);
ALTER TABLE debt_payments ADD COLUMN goods_cost NUMERIC(14, 2) NOT NULL DEFAULT 0 CHECK (goods_cost >= 0);
ALTER TABLE debt_payments ADD COLUMN cash_received NUMERIC(14, 2) NOT NULL DEFAULT 0 CHECK (cash_received >= 0);
ALTER TABLE debt_payments ADD COLUMN branch_id UUID REFERENCES branches (id);
ALTER TABLE debt_payments ALTER COLUMN method DROP NOT NULL;   -- a pure exchange has no money method
CREATE INDEX idx_debt_payments_gain ON debt_payments (branch_id, payment_date) WHERE settlement_type <> 'MONEY';

CREATE TABLE debt_payment_items (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id      UUID           NOT NULL REFERENCES debt_payments (id),
    debt_item_id    UUID REFERENCES debt_items (id),
    product_id      UUID           NOT NULL REFERENCES products (id),
    quantity        INTEGER        NOT NULL CHECK (quantity > 0),
    unit_value      NUMERIC(14, 2) NOT NULL CHECK (unit_value >= 0),
    line_value      NUMERIC(14, 2) NOT NULL CHECK (line_value >= 0),
    cost_total      NUMERIC(14, 2) NOT NULL CHECK (cost_total >= 0),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version         BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX idx_debt_payment_items_payment ON debt_payment_items (payment_id);
CREATE INDEX idx_debt_payment_items_debt_item ON debt_payment_items (debt_item_id);

-- Products given to a supplier leave stock through the stock ledger like every other movement.
ALTER TABLE stock_history DROP CONSTRAINT stock_history_movement_type_check;
ALTER TABLE stock_history ADD CONSTRAINT stock_history_movement_type_check CHECK (movement_type IN
    ('PURCHASE', 'SALE', 'TRANSFER_OUT', 'TRANSFER_IN',
     'CUSTOMER_RETURN', 'SUPPLIER_RETURN', 'ADJUSTMENT', 'DAMAGED', 'LOST', 'SALE_VOID',
     'BATCH_ADDED', 'WAREHOUSE_RECEIPT', 'WAREHOUSE_ISSUE', 'SUPPLIER_SETTLEMENT'));
ALTER TABLE stock_history DROP CONSTRAINT stock_history_reference_type_check;
ALTER TABLE stock_history ADD CONSTRAINT stock_history_reference_type_check CHECK (reference_type IN
    ('PURCHASE_ORDER', 'SALE', 'TRANSFER', 'CUSTOMER_RETURN',
     'SUPPLIER_RETURN', 'MANUAL_ADJUSTMENT', 'SALE_VOID', 'WAREHOUSE_ENTRY', 'DEBT_SETTLEMENT'));

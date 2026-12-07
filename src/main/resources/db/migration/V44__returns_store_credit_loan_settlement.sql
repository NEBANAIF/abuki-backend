-- SALES RETURNS, "GIVE ON CREDIT" AND LOAN SETTLEMENT
--  * A customer return can be refunded in money, or settled by exchanging the same / a different product, now or later.
--    What is not settled at once becomes an OPEN obligation in My Credits & Loans (type CUSTOMER_REFUND) with an expected date.
--  * POS can give products to a neighbouring store on credit: a loan (kind STORE_CREDIT) is opened, nothing is paid.
--  * A loan can be settled with money, by receiving the original product back, or by receiving a different product.

-- ---- customer returns: how it is settled and when
ALTER TABLE customer_returns ADD COLUMN settlement_type VARCHAR(20) NOT NULL DEFAULT 'MONEY_REFUND'
    CHECK (settlement_type IN ('MONEY_REFUND', 'EXCHANGE_SAME', 'EXCHANGE_DIFFERENT'));
ALTER TABLE customer_returns ADD COLUMN expected_date DATE;

-- ---- debts: an obligation to a customer, linked to its return
ALTER TABLE debts DROP CONSTRAINT debts_debt_type_check;
ALTER TABLE debts ADD CONSTRAINT debts_debt_type_check CHECK (debt_type IN
    ('BANK_LOAN', 'SUPPLIER_CREDIT', 'PERSONAL', 'OTHER', 'CUSTOMER_REFUND'));
ALTER TABLE debts ADD COLUMN customer_return_id UUID REFERENCES customer_returns (id);
CREATE INDEX idx_debts_customer_return ON debts (customer_return_id) WHERE customer_return_id IS NOT NULL;

-- ---- loans: where it came from
ALTER TABLE loans ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'CREDIT_SALE'
    CHECK (kind IN ('CREDIT_SALE', 'STORE_CREDIT'));

-- ---- loan settlements made with products
CREATE TABLE loan_settlements (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id             UUID           NOT NULL REFERENCES loans (id),
    settlement_type     VARCHAR(20)    NOT NULL CHECK (settlement_type IN ('RETURN_SAME', 'EXCHANGE_DIFFERENT')),
    settlement_date     DATE           NOT NULL,
    -- how much of the loan this step settled
    amount_credited     NUMERIC(14, 2) NOT NULL CHECK (amount_credited >= 0),
    -- exchange: agreed value of the goods received; cash_paid_out = the part above what was still owed (we pay it back)
    goods_value         NUMERIC(14, 2) NOT NULL DEFAULT 0 CHECK (goods_value >= 0),
    cash_paid_out       NUMERIC(14, 2) NOT NULL DEFAULT 0 CHECK (cash_paid_out >= 0),
    customer_return_id  UUID REFERENCES customer_returns (id),
    note                VARCHAR(400),
    created_by          UUID           NOT NULL REFERENCES app_users (id),
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version             BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX idx_loan_settlements_loan ON loan_settlements (loan_id);

CREATE TABLE loan_settlement_items (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id  UUID           NOT NULL REFERENCES loan_settlements (id),
    product_id     UUID           NOT NULL REFERENCES products (id),
    quantity       INTEGER        NOT NULL CHECK (quantity > 0),
    unit_value     NUMERIC(14, 2) NOT NULL CHECK (unit_value >= 0),
    line_value     NUMERIC(14, 2) NOT NULL CHECK (line_value >= 0),
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version        BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX idx_loan_settlement_items_settlement ON loan_settlement_items (settlement_id);

-- ---- ledgers: new kinds of movement
ALTER TABLE payments DROP CONSTRAINT payments_reference_type_check;
ALTER TABLE payments ADD CONSTRAINT payments_reference_type_check CHECK (reference_type IN
    ('SALE', 'LOAN_PAYMENT', 'SUPPLIER_PAYMENT', 'CUSTOMER_REFUND'));

ALTER TABLE financial_transactions DROP CONSTRAINT financial_transactions_reference_type_check;
ALTER TABLE financial_transactions ADD CONSTRAINT financial_transactions_reference_type_check CHECK (reference_type IN
    ('SALE', 'EXPENSE', 'LOAN_PAYMENT', 'CUSTOMER_RETURN', 'SALE_VOID', 'DEBT_PAYMENT', 'LOAN_SETTLEMENT'));

ALTER TABLE stock_history DROP CONSTRAINT stock_history_movement_type_check;
ALTER TABLE stock_history ADD CONSTRAINT stock_history_movement_type_check CHECK (movement_type IN
    ('PURCHASE', 'SALE', 'TRANSFER_OUT', 'TRANSFER_IN',
     'CUSTOMER_RETURN', 'SUPPLIER_RETURN', 'ADJUSTMENT', 'DAMAGED', 'LOST', 'SALE_VOID',
     'BATCH_ADDED', 'WAREHOUSE_RECEIPT', 'WAREHOUSE_ISSUE', 'SUPPLIER_SETTLEMENT',
     'CUSTOMER_EXCHANGE', 'LOAN_SETTLEMENT_IN'));
ALTER TABLE stock_history DROP CONSTRAINT stock_history_reference_type_check;
ALTER TABLE stock_history ADD CONSTRAINT stock_history_reference_type_check CHECK (reference_type IN
    ('PURCHASE_ORDER', 'SALE', 'TRANSFER', 'CUSTOMER_RETURN',
     'SUPPLIER_RETURN', 'MANUAL_ADJUSTMENT', 'SALE_VOID', 'WAREHOUSE_ENTRY', 'DEBT_SETTLEMENT', 'LOAN_SETTLEMENT'));

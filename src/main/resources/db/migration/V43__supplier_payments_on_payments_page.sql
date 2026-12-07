-- Everything that moves money is a row on the Payments page. Until now only money RECEIVED (sales, loan collections) was.
-- Money paid to a supplier (credit repayments, goods bought next door and paid at once) is money OUT; cash a supplier
-- pays back to us (an exchange worth more than was owed) is money IN. Existing rows are all money in.
ALTER TABLE payments ADD COLUMN direction VARCHAR(3) NOT NULL DEFAULT 'IN' CHECK (direction IN ('IN', 'OUT'));

ALTER TABLE financial_transactions DROP CONSTRAINT financial_transactions_reference_type_check;
ALTER TABLE financial_transactions ADD CONSTRAINT financial_transactions_reference_type_check CHECK (reference_type IN
    ('SALE', 'EXPENSE', 'LOAN_PAYMENT', 'CUSTOMER_RETURN', 'SALE_VOID', 'DEBT_PAYMENT'));

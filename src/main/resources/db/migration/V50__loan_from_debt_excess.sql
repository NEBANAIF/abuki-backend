-- When products given to settle a credit are worth more than what was still owed, the lender owes the difference.
-- That difference becomes a loan (kind DEBT_EXCESS) that has no sale behind it: it points at the credit it came from.
ALTER TABLE loans ALTER COLUMN sale_id DROP NOT NULL;
ALTER TABLE loans ADD COLUMN source_debt_id UUID REFERENCES debts (id);
ALTER TABLE loans ADD COLUMN note VARCHAR(400);
ALTER TABLE loans DROP CONSTRAINT IF EXISTS loans_kind_check;
ALTER TABLE loans ADD CONSTRAINT loans_kind_check CHECK (kind IN ('CREDIT_SALE', 'STORE_CREDIT', 'DEBT_EXCESS'));

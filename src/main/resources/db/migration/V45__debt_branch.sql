-- A credit / loan knows which branch it belongs to: where the goods were bought (supplier credit), where the sale was
-- returned (customer refund), or - for a bank loan or any other credit entered by hand - the branch chosen when it was
-- entered. Paying it defaults to that branch.
ALTER TABLE debts ADD COLUMN branch_id UUID REFERENCES branches (id);
CREATE INDEX idx_debts_branch ON debts (branch_id) WHERE branch_id IS NOT NULL;

UPDATE debts d SET branch_id = po.branch_id
  FROM purchase_orders po
 WHERE d.purchase_order_id = po.id AND d.branch_id IS NULL;

UPDATE debts d SET branch_id = cr.branch_id
  FROM customer_returns cr
 WHERE d.customer_return_id = cr.id AND d.branch_id IS NULL;

-- Buy & Sell credits were written as "Bought outside for sale <number>": take the branch of that sale.
UPDATE debts d SET branch_id = s.branch_id
  FROM sales s
 WHERE d.branch_id IS NULL AND d.description = 'Bought outside for sale ' || s.sale_number;

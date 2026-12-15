-- A free-text remark the cashier can attach to a sale at checkout (why it was entered late, who agreed a price...).
ALTER TABLE sales ADD COLUMN remark VARCHAR(500);

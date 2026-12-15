-- Products created by the Excel import were never ticked at any branch (the Branch Products page showed them unticked, so
-- branch-filtered lists such as POS search did not offer them). New imports now tick them like any new product; this ticks
-- the earlier ones: only products with NO tick at any branch (an admin who unticked a product at some branches is left alone),
-- and never items bought next door, which are meant to stay hidden.
INSERT INTO product_branch_availability (product_id, branch_id)
SELECT p.id, b.id
FROM products p
CROSS JOIN branches b
WHERE p.outside_item = FALSE
  AND NOT EXISTS (SELECT 1 FROM product_branch_availability a WHERE a.product_id = p.id)
ON CONFLICT DO NOTHING;

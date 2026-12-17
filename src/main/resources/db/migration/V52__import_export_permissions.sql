-- Importing and exporting files are now switches of their own. So nobody loses what they could do until now, every role
-- that has any permission keeps Export, and every role that could import (sales: open the POS; products: create products)
-- keeps Import. The admin can then take either away per role on the Roles & Permissions page.
INSERT INTO access_role_permissions (access_role_id, permission)
SELECT DISTINCT access_role_id, 'DATA_EXPORT' FROM access_role_permissions;

INSERT INTO access_role_permissions (access_role_id, permission)
SELECT DISTINCT access_role_id, 'DATA_IMPORT' FROM access_role_permissions
WHERE permission IN ('POS_ACCESS', 'PRODUCT_CREATE');

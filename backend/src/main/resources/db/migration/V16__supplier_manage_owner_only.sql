-- Only the owner adds and edits suppliers: take SUPPLIER_MANAGE away from the org admin.
-- Every other role already has SUPPLIER_VIEW at most.
DELETE FROM role_permissions rp
USING roles r, permissions p
WHERE rp.role_id = r.id
  AND rp.permission_id = p.id
  AND r.code = 'ORG_ADMIN'
  AND p.code = 'SUPPLIER_MANAGE';

UPDATE permissions SET description = 'Add and edit suppliers (owner only)' WHERE code = 'SUPPLIER_MANAGE';

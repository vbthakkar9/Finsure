-- Export one tenant's pharmacy master data to CSV files in the current directory.
-- Copies only: manufacturers, product categories, products (medicines, with their barcodes).
-- Not copied: suppliers, customers, stores, users, stock, purchases, sales.
--
-- Run from an empty folder (the CSV files are written there):
--   psql -h localhost -U finsure -d finsure_dev -v src_tenant="Ramesh Patel Pharma" -f export-master-data.sql
-- Then import the folder with import-master-data.sql.
\set ON_ERROR_STOP on
\encoding UTF8

\if :{?src_tenant}
\else
  \echo 'Usage: psql ... -v src_tenant="Tenant name" -f export-master-data.sql'
  \quit
\endif

CREATE TEMP VIEW src_org AS
SELECT o.id AS organization_id
FROM organizations o
JOIN tenants t ON t.id = o.tenant_id
WHERE t.name = :'src_tenant';

SELECT count(*) = 1 AS src_ok FROM src_org \gset
\if :src_ok
\else
  \echo 'Source tenant not found:' :'src_tenant'
  \quit
\endif

CREATE TEMP VIEW x_manufacturers AS
SELECT m.name, m.short_name, m.status
FROM manufacturers m JOIN src_org USING (organization_id)
ORDER BY m.name;

CREATE TEMP VIEW x_categories AS
SELECT c.id AS old_id, c.parent_id AS old_parent_id, c.name, c.status
FROM product_categories c JOIN src_org USING (organization_id)
ORDER BY c.parent_id NULLS FIRST, c.name;

CREATE TEMP VIEW x_products AS
SELECT p.code, p.name, p.generic_name, p.composition,
       mf.name AS manufacturer_name, p.category_id AS category_old_id,
       p.product_type, p.dosage_form, p.strength,
       pu.code AS pack_unit_code, bu.code AS base_unit_code, p.units_per_pack, p.allow_loose_sale,
       p.hsn_code, tc.code AS tax_code,
       p.mrp, p.purchase_price, p.selling_price, p.ptr, p.pts,
       p.schedule, p.prescription_required, p.status
FROM products p
JOIN src_org USING (organization_id)
LEFT JOIN manufacturers mf ON mf.id = p.manufacturer_id
JOIN units pu ON pu.id = p.pack_unit_id
JOIN units bu ON bu.id = p.base_unit_id
JOIN tax_categories tc ON tc.id = p.tax_category_id
ORDER BY p.code;

CREATE TEMP VIEW x_barcodes AS
SELECT p.code AS product_code, b.barcode, b.barcode_type, b.is_primary
FROM product_barcodes b
JOIN products p ON p.id = b.product_id
JOIN src_org s ON s.organization_id = b.organization_id
ORDER BY p.code, b.barcode;

\copy (SELECT * FROM x_manufacturers) TO 'manufacturers.csv' WITH (FORMAT csv, HEADER)
\copy (SELECT * FROM x_categories) TO 'categories.csv' WITH (FORMAT csv, HEADER)
\copy (SELECT * FROM x_products) TO 'products.csv' WITH (FORMAT csv, HEADER)
\copy (SELECT * FROM x_barcodes) TO 'barcodes.csv' WITH (FORMAT csv, HEADER)

\echo 'Export finished. Rows written:'
SELECT 'manufacturers' AS data, count(*) AS rows FROM x_manufacturers
UNION ALL SELECT 'categories', count(*) FROM x_categories
UNION ALL SELECT 'products', count(*) FROM x_products
UNION ALL SELECT 'barcodes', count(*) FROM x_barcodes;

-- Import master data CSV files (made by export-master-data.sql) into an existing tenant.
-- Run from the folder that holds the CSV files:
--   psql -h localhost -U finsure -d finsure -v tgt_tenant="Tenant name" -f import-master-data.sql
-- Add  -v dry_run=1  to check everything and roll back without saving.
--
-- The target tenant must already exist (create it in the Platform console first).
-- New IDs are generated. Units and tax categories are matched by code, manufacturers by name,
-- categories by parent + name, products by code. Suppliers, customers, stores and users are not touched.
-- Rows that already exist in the target (same code or name) are skipped, so it is safe to re-run.
-- Everything runs in one transaction: on any error nothing is saved.
\set ON_ERROR_STOP on
\encoding UTF8

\if :{?tgt_tenant}
\else
  \echo 'Usage: psql ... -v tgt_tenant="Tenant name" [-v dry_run=1] -f import-master-data.sql'
  \quit
\endif

BEGIN;

CREATE TEMP TABLE tgt ON COMMIT DROP AS
SELECT o.tenant_id, o.id AS org_id
FROM organizations o
JOIN tenants t ON t.id = o.tenant_id
WHERE t.name = :'tgt_tenant';

SELECT count(*) = 1 AS tgt_ok FROM tgt \gset
\if :tgt_ok
\else
  \echo 'Target tenant not found:' :'tgt_tenant'
  ROLLBACK;
  \quit
\endif

-- ------------------------------------------------------------------ staging
CREATE TEMP TABLE s_manufacturers (name text, short_name text, status text) ON COMMIT DROP;
CREATE TEMP TABLE s_categories (old_id uuid, old_parent_id uuid, name text, status text) ON COMMIT DROP;
CREATE TEMP TABLE s_products (
    code text, name text, generic_name text, composition text,
    manufacturer_name text, category_old_id uuid,
    product_type text, dosage_form text, strength text,
    pack_unit_code text, base_unit_code text, units_per_pack int, allow_loose_sale boolean,
    hsn_code text, tax_code text,
    mrp numeric, purchase_price numeric, selling_price numeric, ptr numeric, pts numeric,
    schedule text, prescription_required boolean, status text) ON COMMIT DROP;
CREATE TEMP TABLE s_barcodes (product_code text, barcode text, barcode_type text, is_primary boolean) ON COMMIT DROP;
\copy s_manufacturers FROM 'manufacturers.csv' WITH (FORMAT csv, HEADER)
\copy s_categories FROM 'categories.csv' WITH (FORMAT csv, HEADER)
\copy s_products FROM 'products.csv' WITH (FORMAT csv, HEADER)
\copy s_barcodes FROM 'barcodes.csv' WITH (FORMAT csv, HEADER)

-- Units and tax categories are seeded per organization; every code used must exist in the target.
SELECT coalesce(string_agg(DISTINCT x.code, ', '), '') AS missing_codes
FROM (SELECT 'unit ' || pack_unit_code AS code, pack_unit_code AS c, 'U' AS k FROM s_products
      UNION SELECT 'unit ' || base_unit_code, base_unit_code, 'U' FROM s_products
      UNION SELECT 'tax ' || tax_code, tax_code, 'T' FROM s_products) x
CROSS JOIN tgt
WHERE (x.k = 'U' AND NOT EXISTS (SELECT 1 FROM units u WHERE u.organization_id = tgt.org_id AND u.code = x.c))
   OR (x.k = 'T' AND NOT EXISTS (SELECT 1 FROM tax_categories t WHERE t.organization_id = tgt.org_id AND t.code = x.c))
\gset
SELECT :'missing_codes' = '' AS codes_ok \gset
\if :codes_ok
\else
  \echo 'Missing in target organization (create them first):' :'missing_codes'
  ROLLBACK;
  \quit
\endif

-- ------------------------------------------------------------------ manufacturers
INSERT INTO manufacturers (tenant_id, organization_id, name, short_name, status)
SELECT tgt.tenant_id, tgt.org_id, s.name, s.short_name, s.status
FROM s_manufacturers s CROSS JOIN tgt
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------ categories (parents first)
CREATE TEMP TABLE cat_map (old_id uuid PRIMARY KEY, new_id uuid NOT NULL) ON COMMIT DROP;

DO $$
DECLARE
    n       int;
    v_tenant uuid;
    v_org    uuid;
BEGIN
    SELECT tenant_id, org_id INTO v_tenant, v_org FROM tgt;
    LOOP
        INSERT INTO product_categories (tenant_id, organization_id, parent_id, name, status)
        SELECT v_tenant, v_org, pm.new_id, s.name, s.status
        FROM s_categories s
        LEFT JOIN cat_map pm ON pm.old_id = s.old_parent_id
        WHERE NOT EXISTS (SELECT 1 FROM cat_map m WHERE m.old_id = s.old_id)
          AND (s.old_parent_id IS NULL OR pm.new_id IS NOT NULL)
        ON CONFLICT DO NOTHING;

        INSERT INTO cat_map (old_id, new_id)
        SELECT s.old_id, c.id
        FROM s_categories s
        LEFT JOIN cat_map pm ON pm.old_id = s.old_parent_id
        JOIN product_categories c ON c.organization_id = v_org
                                 AND c.parent_id IS NOT DISTINCT FROM pm.new_id
                                 AND lower(c.name) = lower(s.name)
        WHERE NOT EXISTS (SELECT 1 FROM cat_map m WHERE m.old_id = s.old_id)
          AND (s.old_parent_id IS NULL OR pm.new_id IS NOT NULL);

        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
    END LOOP;
END $$;

-- ------------------------------------------------------------------ products
INSERT INTO products (tenant_id, organization_id, code, name, generic_name, composition,
                      manufacturer_id, category_id, product_type, dosage_form, strength,
                      pack_unit_id, base_unit_id, units_per_pack, allow_loose_sale, hsn_code, tax_category_id,
                      mrp, purchase_price, selling_price, ptr, pts, schedule, prescription_required, status)
SELECT tgt.tenant_id, tgt.org_id, s.code, s.name, s.generic_name, s.composition,
       m.id, cm.new_id, s.product_type, s.dosage_form, s.strength,
       pu.id, bu.id, s.units_per_pack, s.allow_loose_sale, s.hsn_code, tc.id,
       s.mrp, s.purchase_price, s.selling_price, s.ptr, s.pts, s.schedule, s.prescription_required, s.status
FROM s_products s
CROSS JOIN tgt
LEFT JOIN manufacturers m ON m.organization_id = tgt.org_id AND lower(m.name) = lower(s.manufacturer_name)
LEFT JOIN cat_map cm ON cm.old_id = s.category_old_id
JOIN units pu ON pu.organization_id = tgt.org_id AND pu.code = s.pack_unit_code
JOIN units bu ON bu.organization_id = tgt.org_id AND bu.code = s.base_unit_code
JOIN tax_categories tc ON tc.organization_id = tgt.org_id AND tc.code = s.tax_code
ON CONFLICT DO NOTHING;

INSERT INTO product_barcodes (tenant_id, organization_id, product_id, barcode, barcode_type, is_primary)
SELECT tgt.tenant_id, tgt.org_id, p.id, s.barcode, s.barcode_type, s.is_primary
FROM s_barcodes s
CROSS JOIN tgt
JOIN products p ON p.organization_id = tgt.org_id AND p.code = s.product_code
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------ summary
\echo 'Rows in files vs rows now in the target organization:'
SELECT 'manufacturers' AS data, (SELECT count(*) FROM s_manufacturers) AS in_files,
       (SELECT count(*) FROM manufacturers x, tgt WHERE x.organization_id = tgt.org_id) AS in_target
UNION ALL SELECT 'categories', (SELECT count(*) FROM s_categories),
       (SELECT count(*) FROM product_categories x, tgt WHERE x.organization_id = tgt.org_id)
UNION ALL SELECT 'products', (SELECT count(*) FROM s_products),
       (SELECT count(*) FROM products x, tgt WHERE x.organization_id = tgt.org_id)
UNION ALL SELECT 'barcodes', (SELECT count(*) FROM s_barcodes),
       (SELECT count(*) FROM product_barcodes x, tgt WHERE x.organization_id = tgt.org_id);

\if :{?dry_run}
  ROLLBACK;
  \echo 'Dry run: nothing was saved.'
\else
  COMMIT;
  \echo 'Import committed.'
\endif

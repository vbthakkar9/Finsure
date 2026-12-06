-- =====================================================================
-- V12: reporting (Phase 9)
--   report exports as background jobs (export_jobs / attachments from V5 come into use),
--   the export permission, report settings and indexes for date-range reports.
-- =====================================================================

ALTER TABLE export_jobs ADD COLUMN row_count INTEGER;
ALTER TABLE export_jobs ADD COLUMN file_name VARCHAR(255);
ALTER TABLE export_jobs ADD COLUMN title VARCHAR(200);
ALTER TABLE export_jobs ADD COLUMN size_bytes BIGINT;
-- EXPIRED: the file was removed after the retention period.
ALTER TABLE export_jobs DROP CONSTRAINT export_jobs_status_check;
ALTER TABLE export_jobs ADD CONSTRAINT export_jobs_status_check
    CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED', 'EXPIRED'));
ALTER TABLE export_jobs ADD CONSTRAINT fk_export_jobs_org_tenant
    FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id);
CREATE INDEX ix_export_jobs_creator ON export_jobs (created_by, created_at DESC);
CREATE INDEX ix_export_jobs_status ON export_jobs (status) WHERE status IN ('PENDING', 'RUNNING');

-- Date-range reports and dashboard aggregates.
CREATE INDEX ix_sales_invoices_org_date ON sales_invoices (organization_id, invoice_date);
CREATE INDEX ix_sales_returns_org_date ON sales_returns (organization_id, return_date);
CREATE INDEX ix_purchase_invoices_org_received ON purchase_invoices (organization_id, received_date)
    WHERE status = 'POSTED';
CREATE INDEX ix_stock_movements_store_time ON stock_movements (store_id, occurred_at);
CREATE INDEX ix_sales_invoice_lines_invoice ON sales_invoice_lines (invoice_id, product_id);
CREATE INDEX ix_purchase_invoice_lines_invoice ON purchase_invoice_lines (invoice_id, product_id);

-- Permission ----------------------------------------------------------------
-- Read-only: exporting data you may already view keeps working after the subscription ends.
INSERT INTO permissions (code, name, module_code, category, description, scope_level, is_read_only) VALUES
    ('REPORT_EXPORT', 'Export reports', 'PHARMACY', 'REPORTS', 'Download reports as Excel, PDF or CSV', 'STORE', TRUE);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'REPORT_EXPORT'
WHERE r.code IN ('OWNER', 'ORG_ADMIN', 'STORE_MANAGER', 'ACCOUNTANT');

-- Configuration ----------------------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('reports.direct_download_max_rows', 'PHARMACY', 'REPORTS', 'Direct download limit (rows)',
 'Larger exports are prepared in the background and listed under My exports', 'INTEGER',
 NULL, 100, 50000, NULL, '5000', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('reports.export_retention_days', 'PHARMACY', 'REPORTS', 'Keep exported files (days)', NULL, 'INTEGER',
 NULL, 1, 90, NULL, '7', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('reports.dead_stock_days', 'PHARMACY', 'REPORTS', 'Dead stock after (days without sale)', NULL, 'INTEGER',
 NULL, 7, 730, NULL, '90', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 30);

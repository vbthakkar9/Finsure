-- =====================================================================
-- V7: Reference data required for the platform to function.
-- No tenant/business data is seeded here. Future modules add their own
-- permissions, roles grants and configuration definitions in their own
-- migrations.
-- =====================================================================

-- Modules -------------------------------------------------------------
INSERT INTO module_definitions (code, name, description, is_available, is_core, display_order) VALUES
    ('PLATFORM',   'Platform',   'Organizations, users, roles, configuration, audit', TRUE,  TRUE,  0),
    ('PHARMACY',   'Pharmacy',   'Pharmacy store management',                         TRUE,  FALSE, 10),
    ('ACCOUNTING', 'Accounting', 'Double-entry accounting',                           TRUE,  FALSE, 20),
    ('HOSPITAL',   'Hospital',   'Hospital management (planned)',                     FALSE, FALSE, 30),
    ('LABORATORY', 'Laboratory', 'Laboratory management (planned)',                   FALSE, FALSE, 40);

INSERT INTO feature_definitions (module_code, code, name, description, default_enabled) VALUES
    ('PLATFORM', 'MULTI_COMPANY', 'Multiple companies', 'Allow more than one legal entity per organization', TRUE),
    ('PLATFORM', 'BRANCHES',      'Branches',           'Optional branches under a store',                   TRUE),
    ('PLATFORM', 'WAREHOUSES',    'Warehouses',         'Optional warehouse stock locations under a store',   TRUE);

-- Permissions (platform module) ----------------------------------------
INSERT INTO permissions (code, name, module_code, category, description) VALUES
    ('ORG_VIEW',             'View organization',       'PLATFORM', 'ORGANIZATION', 'View organization profile'),
    ('ORG_MANAGE',           'Manage organization',     'PLATFORM', 'ORGANIZATION', 'Edit organization, create organizations'),
    ('COMPANY_VIEW',         'View companies',          'PLATFORM', 'COMPANY',      'View companies and GST registrations'),
    ('COMPANY_MANAGE',       'Manage companies',        'PLATFORM', 'COMPANY',      'Create/edit companies and GST registrations'),
    ('STORE_VIEW',           'View stores',             'PLATFORM', 'STORE',        'View store details'),
    ('STORE_MANAGE',         'Manage stores',           'PLATFORM', 'STORE',        'Create/edit stores'),
    ('BRANCH_MANAGE',        'Manage branches',         'PLATFORM', 'STORE',        'Create/edit optional branches'),
    ('WAREHOUSE_MANAGE',     'Manage warehouses',       'PLATFORM', 'STORE',        'Enable and manage warehouses'),
    ('USER_VIEW',            'View users',              'PLATFORM', 'USER',         'View organization members'),
    ('USER_MANAGE',          'Manage users',            'PLATFORM', 'USER',         'Invite users and assign roles'),
    ('USER_SESSION_REVOKE',  'Revoke user sessions',    'PLATFORM', 'USER',         'Terminate active sessions of members'),
    ('ROLE_VIEW',            'View roles',              'PLATFORM', 'ROLE',         'View roles and permissions'),
    ('ROLE_MANAGE',          'Manage roles',            'PLATFORM', 'ROLE',         'Create/edit custom roles'),
    ('CONFIG_VIEW',          'View configuration',      'PLATFORM', 'CONFIGURATION','View effective configuration'),
    ('CONFIG_MANAGE',        'Manage configuration',    'PLATFORM', 'CONFIGURATION','Change configuration overrides'),
    ('DASHBOARD_VIEW',       'View dashboard',          'PLATFORM', 'DASHBOARD',    'View dashboards'),
    ('AUDIT_VIEW',           'View audit log',          'PLATFORM', 'AUDIT',        'View audit history'),
    ('SUBSCRIPTION_VIEW',    'View subscription',       'PLATFORM', 'SUBSCRIPTION', 'View plan and usage'),
    ('SUBSCRIPTION_MANAGE',  'Manage subscription',     'PLATFORM', 'SUBSCRIPTION', 'Change plan and modules');

-- System role templates --------------------------------------------------
INSERT INTO roles (code, name, description, scope_level, is_system) VALUES
    ('OWNER',            'Owner',            'Full control over the organization',           'ORGANIZATION', TRUE),
    ('ORG_ADMIN',        'Administrator',    'Administers the organization (no billing plan)','ORGANIZATION', TRUE),
    ('COMPANY_MANAGER',  'Company manager',  'Manages one company and its stores',           'COMPANY',      TRUE),
    ('ACCOUNTANT',       'Accountant',       'Read access for accounting staff',             'COMPANY',      TRUE),
    ('STORE_MANAGER',    'Store manager',    'Manages one store',                            'STORE',        TRUE),
    ('BILLING_OPERATOR', 'Billing operator', 'Counter staff for one store',                  'STORE',        TRUE);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p
WHERE r.code = 'OWNER' AND r.is_system;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p
WHERE r.code = 'ORG_ADMIN' AND r.is_system AND p.code <> 'SUBSCRIPTION_MANAGE';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'COMPANY_VIEW', 'COMPANY_MANAGE', 'STORE_VIEW', 'STORE_MANAGE', 'BRANCH_MANAGE', 'WAREHOUSE_MANAGE',
    'USER_VIEW', 'CONFIG_VIEW', 'CONFIG_MANAGE', 'DASHBOARD_VIEW', 'AUDIT_VIEW')
WHERE r.code = 'COMPANY_MANAGER' AND r.is_system;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'COMPANY_VIEW', 'STORE_VIEW', 'CONFIG_VIEW', 'DASHBOARD_VIEW')
WHERE r.code = 'ACCOUNTANT' AND r.is_system;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'STORE_VIEW', 'STORE_MANAGE', 'BRANCH_MANAGE', 'WAREHOUSE_MANAGE', 'USER_VIEW',
    'CONFIG_VIEW', 'CONFIG_MANAGE', 'DASHBOARD_VIEW')
WHERE r.code = 'STORE_MANAGER' AND r.is_system;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('STORE_VIEW', 'DASHBOARD_VIEW')
WHERE r.code = 'BILLING_OPERATOR' AND r.is_system;

-- Default trial plan ---------------------------------------------------------
INSERT INTO subscription_plans (code, name, description, max_organizations, max_companies, max_stores, max_users,
                                storage_limit_mb, price, billing_period, trial_days, is_default_trial)
VALUES ('TRIAL', 'Trial', 'Free evaluation plan', 1, 3, 5, 15, 1024, 0, 'TRIAL', 30, TRUE);

INSERT INTO subscription_plan_modules (plan_id, module_code)
SELECT p.id, m.code FROM subscription_plans p
JOIN module_definitions m ON m.code IN ('PLATFORM', 'PHARMACY', 'ACCOUNTING')
WHERE p.code = 'TRIAL';

-- Configuration definitions ------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
-- General
('general.currency', 'PLATFORM', 'GENERAL', 'Currency', 'ISO 4217 currency code', 'STRING', NULL, NULL, NULL,
 '^[A-Z]{3}$', '"INR"', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('general.timezone', 'PLATFORM', 'GENERAL', 'Time zone', 'IANA time zone', 'STRING', NULL, NULL, NULL,
 '^[A-Za-z_]+(/[A-Za-z_+-]+)*$', '"Asia/Kolkata"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE','USER'], TRUE, FALSE, 'CONFIG_MANAGE', 20),
('general.date_format', 'PLATFORM', 'GENERAL', 'Date format', NULL, 'ENUM', '["DD-MM-YYYY","DD/MM/YYYY","YYYY-MM-DD","MM/DD/YYYY"]', NULL, NULL,
 NULL, '"DD-MM-YYYY"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE','USER'], TRUE, FALSE, 'CONFIG_MANAGE', 30),
('general.number_format', 'PLATFORM', 'GENERAL', 'Number format', 'Locale used for number grouping', 'ENUM', '["en-IN","en-US"]', NULL, NULL,
 NULL, '"en-IN"', ARRAY['PLATFORM','ORGANIZATION','USER'], TRUE, FALSE, 'CONFIG_MANAGE', 40),
('general.financial_year_start_month', 'PLATFORM', 'GENERAL', 'Financial year start month', '1 = January, 4 = April', 'INTEGER', NULL, 1, 12,
 NULL, '4', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
-- Billing
('billing.invoice_prefix', 'PHARMACY', 'BILLING', 'Invoice prefix', NULL, 'STRING', NULL, NULL, NULL,
 '^[A-Za-z0-9/_-]{0,12}$', '"INV"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('billing.invoice_sequence_scope', 'PHARMACY', 'BILLING', 'Invoice sequence scope', 'Which entity owns an invoice number series', 'ENUM',
 '["STORE","COMPANY","GST_REGISTRATION"]', NULL, NULL, NULL, '"STORE"', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('billing.invoice_number_padding', 'PHARMACY', 'BILLING', 'Invoice number padding', 'Digits in the running number', 'INTEGER', NULL, 1, 12,
 NULL, '6', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('billing.print_format', 'PHARMACY', 'BILLING', 'Invoice print format', NULL, 'ENUM', '["THERMAL_80MM","THERMAL_58MM","A4","A5"]', NULL, NULL,
 NULL, '"THERMAL_80MM"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 40),
('billing.pricing_mode', 'PHARMACY', 'BILLING', 'Pricing mode', 'Whether selling prices include GST', 'ENUM', '["TAX_INCLUSIVE","TAX_EXCLUSIVE"]', NULL, NULL,
 NULL, '"TAX_INCLUSIVE"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
('billing.max_discount_percent', 'PHARMACY', 'BILLING', 'Maximum line discount %', 'Above this, discount override permission is required', 'DECIMAL', NULL, 0, 100,
 NULL, '10', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 60),
('billing.round_off_rule', 'PHARMACY', 'BILLING', 'Round-off rule', NULL, 'ENUM', '["NONE","NEAREST_1","NEAREST_0_50","DOWN_1"]', NULL, NULL,
 NULL, '"NEAREST_1"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 70),
('billing.payment_methods', 'PHARMACY', 'BILLING', 'Payment methods', 'Enabled tender types', 'JSON', NULL, NULL, NULL,
 NULL, '["CASH","UPI","CARD","CREDIT"]', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 80),
('billing.credit_sales_enabled', 'PHARMACY', 'BILLING', 'Credit sales enabled', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 90),
-- Inventory
('inventory.negative_stock_allowed', 'PHARMACY', 'INVENTORY', 'Allow negative stock', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('inventory.valuation_method', 'PHARMACY', 'INVENTORY', 'Stock valuation method', NULL, 'ENUM', '["FIFO","WEIGHTED_AVERAGE"]', NULL, NULL,
 NULL, '"FIFO"', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('inventory.batch_selection', 'PHARMACY', 'INVENTORY', 'Batch selection', 'FEFO = first expiry first out', 'ENUM', '["FEFO","MANUAL"]', NULL, NULL,
 NULL, '"FEFO"', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('inventory.expiry_alert_days', 'PHARMACY', 'INVENTORY', 'Expiry alert period (days)', NULL, 'INTEGER', NULL, 1, 730,
 NULL, '90', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 40),
('inventory.adjustment_requires_approval', 'PHARMACY', 'INVENTORY', 'Stock adjustment approval', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
-- Purchase
('purchase.approval_required', 'PHARMACY', 'PURCHASE', 'Purchase approval required', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','COMPANY','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('purchase.free_quantity_enabled', 'PHARMACY', 'PURCHASE', 'Free quantity support', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('purchase.return_window_days', 'PHARMACY', 'PURCHASE', 'Purchase return window (days)', NULL, 'INTEGER', NULL, 0, 3650,
 NULL, '180', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('purchase.default_credit_days', 'PHARMACY', 'PURCHASE', 'Default supplier credit days', NULL, 'INTEGER', NULL, 0, 365,
 NULL, '30', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 40),
-- GST
('gst.tax_calculation', 'PHARMACY', 'GST', 'GST calculation level', NULL, 'ENUM', '["LINE_LEVEL","INVOICE_LEVEL"]', NULL, NULL,
 NULL, '"LINE_LEVEL"', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('gst.cess_enabled', 'PHARMACY', 'GST', 'Cess enabled', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','COMPANY'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
-- Security (identity is global, so these are platform-wide)
('security.password_min_length', 'PLATFORM', 'SECURITY', 'Minimum password length', NULL, 'INTEGER', NULL, 8, 128,
 NULL, '8', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 10),
('security.password_require_mixed', 'PLATFORM', 'SECURITY', 'Require letters and digits', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 20),
('security.session_timeout_minutes', 'PLATFORM', 'SECURITY', 'Session idle timeout (minutes)', NULL, 'INTEGER', NULL, 5, 1440,
 NULL, '30', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 30),
('security.max_concurrent_sessions', 'PLATFORM', 'SECURITY', 'Maximum concurrent sessions per user', 'Oldest session is ended when exceeded', 'INTEGER', NULL, 1, 50,
 NULL, '5', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 40),
('security.password_reset_token_minutes', 'PLATFORM', 'SECURITY', 'Password reset link validity (minutes)', NULL, 'INTEGER', NULL, 5, 1440,
 NULL, '30', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 50),
('audit.configuration_changes_enabled', 'PLATFORM', 'SECURITY', 'Audit configuration changes', 'Always on for sensitive keys', 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION'], FALSE, TRUE, 'CONFIG_MANAGE', 60);

-- Notification templates ----------------------------------------------------
INSERT INTO notification_templates (code, channel, locale, subject, body) VALUES
('PASSWORD_RESET', 'EMAIL', 'en', 'Reset your Finsure password',
 'Hello {{name}},' || chr(10) || chr(10) ||
 'We received a request to reset your Finsure password. Open the link below to choose a new password:' || chr(10) ||
 '{{resetLink}}' || chr(10) || chr(10) ||
 'The link expires in {{expiryMinutes}} minutes. If you did not request this, you can ignore this email.'),
('WELCOME', 'IN_APP', 'en', 'Welcome to Finsure',
 'Your organization {{organizationName}} is ready. Add more stores from Onboarding at any time.');

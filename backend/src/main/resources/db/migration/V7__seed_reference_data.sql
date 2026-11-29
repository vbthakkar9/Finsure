-- =====================================================================
-- V7: Reference data required for the platform to function.
-- No tenant, business or plan data is seeded: platform administrators create plans and tenants.
-- Later modules add their own permissions, role grants and configuration definitions.
-- =====================================================================

-- Modules -------------------------------------------------------------
INSERT INTO module_definitions (code, name, description, is_available, is_core, display_order) VALUES
    ('PLATFORM',   'Platform',   'Organization, stores, users, configuration, audit', TRUE, TRUE,  0),
    ('PHARMACY',   'Pharmacy',   'Pharmacy store management',                         TRUE, FALSE, 10),
    ('ACCOUNTING', 'Accounting', 'Double-entry accounting',                           TRUE, FALSE, 20);

-- Permissions (platform module) ----------------------------------------
-- scope_level ORGANIZATION = only organization roles may hold it; STORE = any role.
INSERT INTO permissions (code, name, module_code, category, description, scope_level, is_read_only) VALUES
    ('ORG_VIEW',            'View organization',      'PLATFORM', 'ORGANIZATION', 'View the organization profile, legal details and GST registrations', 'ORGANIZATION', TRUE),
    ('ORG_MANAGE',          'Manage organization',    'PLATFORM', 'ORGANIZATION', 'Edit the organization profile, legal details and GST registrations', 'ORGANIZATION', FALSE),
    ('STORE_VIEW',          'View stores',            'PLATFORM', 'STORE',        'View store details',                                    'STORE',        TRUE),
    ('STORE_MANAGE',        'Manage stores',          'PLATFORM', 'STORE',        'Create and edit stores',                                'STORE',        FALSE),
    ('USER_VIEW',           'View users',             'PLATFORM', 'USER',         'View organization members',                             'ORGANIZATION', TRUE),
    ('USER_MANAGE',         'Manage users',           'PLATFORM', 'USER',         'Invite users, assign roles, suspend and remove members', 'ORGANIZATION', FALSE),
    ('USER_SESSION_REVOKE', 'Revoke user sessions',   'PLATFORM', 'USER',         'Sign members out of all devices',                       'ORGANIZATION', TRUE),
    ('CONFIG_VIEW',         'View configuration',     'PLATFORM', 'CONFIGURATION','View effective configuration',                          'STORE',        TRUE),
    ('CONFIG_MANAGE',       'Manage configuration',   'PLATFORM', 'CONFIGURATION','Change configuration overrides',                        'STORE',        FALSE),
    ('DASHBOARD_VIEW',      'View dashboard',         'PLATFORM', 'DASHBOARD',    'View dashboards',                                       'STORE',        TRUE),
    ('AUDIT_VIEW',          'View audit log',         'PLATFORM', 'AUDIT',        'View audit history',                                    'ORGANIZATION', TRUE),
    ('SUBSCRIPTION_VIEW',   'View subscription',      'PLATFORM', 'SUBSCRIPTION', 'View plan and usage',                                   'ORGANIZATION', TRUE),
    ('MODULE_MANAGE',       'Manage modules',         'PLATFORM', 'SUBSCRIPTION', 'Turn modules included in the plan on or off',           'ORGANIZATION', FALSE);

-- Built-in roles --------------------------------------------------------
INSERT INTO roles (code, name, description, scope_level, sort_order) VALUES
    ('OWNER',            'Owner',            'Full control over the organization',                 'ORGANIZATION', 10),
    ('ORG_ADMIN',        'Administrator',    'Runs the organization, its stores and its users',    'ORGANIZATION', 20),
    ('ACCOUNTANT',       'Accountant',       'Read access to the organization and all its stores', 'ORGANIZATION', 30),
    ('STORE_MANAGER',    'Store manager',    'Manages one store',                                  'STORE',        40),
    ('BILLING_OPERATOR', 'Billing operator', 'Counter staff for one store',                        'STORE',        50);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r CROSS JOIN permissions p WHERE r.code IN ('OWNER', 'ORG_ADMIN');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'ORG_VIEW', 'STORE_VIEW', 'USER_VIEW', 'CONFIG_VIEW', 'DASHBOARD_VIEW', 'AUDIT_VIEW', 'SUBSCRIPTION_VIEW')
WHERE r.code = 'ACCOUNTANT';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'STORE_VIEW', 'STORE_MANAGE', 'CONFIG_VIEW', 'CONFIG_MANAGE', 'DASHBOARD_VIEW')
WHERE r.code = 'STORE_MANAGER';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('STORE_VIEW', 'DASHBOARD_VIEW')
WHERE r.code = 'BILLING_OPERATOR';

-- Configuration definitions ------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
-- General
('general.currency', 'PLATFORM', 'GENERAL', 'Currency', 'ISO 4217 currency code', 'STRING', NULL, NULL, NULL,
 '^[A-Z]{3}$', '"INR"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('general.timezone', 'PLATFORM', 'GENERAL', 'Time zone', 'IANA time zone', 'STRING', NULL, NULL, NULL,
 '^[A-Za-z_]+(/[A-Za-z_+-]+)*$', '"Asia/Kolkata"', ARRAY['PLATFORM','ORGANIZATION','STORE','USER'], TRUE, FALSE, 'CONFIG_MANAGE', 20),
('general.date_format', 'PLATFORM', 'GENERAL', 'Date format', NULL, 'ENUM', '["DD-MM-YYYY","DD/MM/YYYY","YYYY-MM-DD","MM/DD/YYYY"]', NULL, NULL,
 NULL, '"DD-MM-YYYY"', ARRAY['PLATFORM','ORGANIZATION','STORE','USER'], TRUE, FALSE, 'CONFIG_MANAGE', 30),
('general.number_format', 'PLATFORM', 'GENERAL', 'Number format', 'Locale used for number grouping', 'ENUM', '["en-IN","en-US"]', NULL, NULL,
 NULL, '"en-IN"', ARRAY['PLATFORM','ORGANIZATION','USER'], TRUE, FALSE, 'CONFIG_MANAGE', 40),
('general.financial_year_start_month', 'PLATFORM', 'GENERAL', 'Financial year start month', '1 = January, 4 = April', 'INTEGER', NULL, 1, 12,
 NULL, '4', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
-- Billing
('billing.invoice_prefix', 'PHARMACY', 'BILLING', 'Invoice prefix', NULL, 'STRING', NULL, NULL, NULL,
 '^[A-Za-z0-9/_-]{0,12}$', '"INV"', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('billing.invoice_sequence_scope', 'PHARMACY', 'BILLING', 'Invoice sequence scope', 'Which entity owns an invoice number series', 'ENUM',
 '["STORE","GST_REGISTRATION"]', NULL, NULL, NULL, '"STORE"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('billing.invoice_number_padding', 'PHARMACY', 'BILLING', 'Invoice number padding', 'Digits in the running number', 'INTEGER', NULL, 1, 12,
 NULL, '6', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('billing.print_format', 'PHARMACY', 'BILLING', 'Invoice print format', NULL, 'ENUM', '["THERMAL_80MM","THERMAL_58MM","A4","A5"]', NULL, NULL,
 NULL, '"THERMAL_80MM"', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 40),
('billing.pricing_mode', 'PHARMACY', 'BILLING', 'Pricing mode', 'Whether selling prices include GST', 'ENUM', '["TAX_INCLUSIVE","TAX_EXCLUSIVE"]', NULL, NULL,
 NULL, '"TAX_INCLUSIVE"', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
('billing.max_discount_percent', 'PHARMACY', 'BILLING', 'Maximum line discount %', 'Above this, discount override permission is required', 'DECIMAL', NULL, 0, 100,
 NULL, '10', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 60),
('billing.round_off_rule', 'PHARMACY', 'BILLING', 'Round-off rule', NULL, 'ENUM', '["NONE","NEAREST_1","NEAREST_0_50","DOWN_1"]', NULL, NULL,
 NULL, '"NEAREST_1"', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 70),
('billing.payment_methods', 'PHARMACY', 'BILLING', 'Payment methods', 'Enabled tender types', 'JSON', NULL, NULL, NULL,
 NULL, '["CASH","UPI","CARD","CREDIT"]', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 80),
('billing.credit_sales_enabled', 'PHARMACY', 'BILLING', 'Credit sales enabled', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 90),
-- Inventory
('inventory.negative_stock_allowed', 'PHARMACY', 'INVENTORY', 'Allow negative stock', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('inventory.valuation_method', 'PHARMACY', 'INVENTORY', 'Stock valuation method', NULL, 'ENUM', '["FIFO","WEIGHTED_AVERAGE"]', NULL, NULL,
 NULL, '"FIFO"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('inventory.batch_selection', 'PHARMACY', 'INVENTORY', 'Batch selection', 'FEFO = first expiry first out', 'ENUM', '["FEFO","MANUAL"]', NULL, NULL,
 NULL, '"FEFO"', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('inventory.expiry_alert_days', 'PHARMACY', 'INVENTORY', 'Expiry alert period (days)', NULL, 'INTEGER', NULL, 1, 730,
 NULL, '90', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 40),
('inventory.adjustment_requires_approval', 'PHARMACY', 'INVENTORY', 'Stock adjustment approval', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
-- Purchase
('purchase.approval_required', 'PHARMACY', 'PURCHASE', 'Purchase approval required', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('purchase.free_quantity_enabled', 'PHARMACY', 'PURCHASE', 'Free quantity support', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('purchase.return_window_days', 'PHARMACY', 'PURCHASE', 'Purchase return window (days)', NULL, 'INTEGER', NULL, 0, 3650,
 NULL, '180', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('purchase.default_credit_days', 'PHARMACY', 'PURCHASE', 'Default supplier credit days', NULL, 'INTEGER', NULL, 0, 365,
 NULL, '30', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 40),
-- GST
('gst.tax_calculation', 'PHARMACY', 'GST', 'GST calculation level', NULL, 'ENUM', '["LINE_LEVEL","INVOICE_LEVEL"]', NULL, NULL,
 NULL, '"LINE_LEVEL"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('gst.cess_enabled', 'PHARMACY', 'GST', 'Cess enabled', NULL, 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'false', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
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
('security.invitation_ttl_hours', 'PLATFORM', 'SECURITY', 'Invitation link validity (hours)', NULL, 'INTEGER', NULL, 1, 720,
 NULL, '72', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 55),
('security.account_setup_ttl_hours', 'PLATFORM', 'SECURITY', 'Account setup link validity (hours)',
 'How long a new owner''s set-password link stays valid', 'INTEGER', NULL, 1, 720,
 NULL, '72', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 56),
('audit.configuration_changes_enabled', 'PLATFORM', 'SECURITY', 'Audit configuration changes',
 'Record changes to non-sensitive settings. Sensitive settings are always audited.', 'BOOLEAN', NULL, NULL, NULL,
 NULL, 'true', ARRAY['PLATFORM','ORGANIZATION'], FALSE, TRUE, 'CONFIG_MANAGE', 60),
-- Subscription
('subscription.reminder_days', 'PLATFORM', 'SUBSCRIPTION', 'Renewal reminder days',
 'Days before the end of a subscription on which owners are reminded, e.g. [15, 7, 1]', 'JSON', NULL, NULL, NULL,
 NULL, '[15, 7, 1]', ARRAY['PLATFORM'], FALSE, FALSE, 'CONFIG_MANAGE', 10);

-- Notification templates ----------------------------------------------------
INSERT INTO notification_templates (code, channel, locale, subject, body) VALUES
('PASSWORD_RESET', 'EMAIL', 'en', 'Reset your Finsure password',
 'Hello {{name}},' || chr(10) || chr(10) ||
 'We received a request to reset your Finsure password. Open the link below to choose a new password:' || chr(10) ||
 '{{resetLink}}' || chr(10) || chr(10) ||
 'The link expires in {{expiryMinutes}} minutes. If you did not request this, you can ignore this email.'),
('WELCOME', 'IN_APP', 'en', 'Welcome to Finsure',
 'Your organization {{organizationName}} is ready. Add more stores from Onboarding at any time.'),
('INVITATION', 'EMAIL', 'en', 'You are invited to {{organizationName}} on Finsure',
 'Hello {{name}},' || chr(10) || chr(10) ||
 '{{inviterName}} invited you to join {{organizationName}} on Finsure as {{roleName}}.' || chr(10) ||
 'Open the link below to accept the invitation:' || chr(10) ||
 '{{acceptLink}}' || chr(10) || chr(10) ||
 'The link expires in {{expiryHours}} hours.'),
('OWNER_WELCOME', 'EMAIL', 'en', 'Your Finsure account for {{tenantName}}',
 'Hello {{name}},' || chr(10) || chr(10) ||
 'A Finsure account was created for {{tenantName}} with you as the owner.' || chr(10) ||
 'Open the link below to choose your password and sign in:' || chr(10) ||
 '{{setupLink}}' || chr(10) || chr(10) ||
 'The link expires in {{expiryHours}} hours.'),
('OWNER_ADDED', 'EMAIL', 'en', 'You are the owner of {{tenantName}} on Finsure',
 'Hello {{name}},' || chr(10) || chr(10) ||
 '{{tenantName}} was set up on Finsure with you as the owner. Sign in with your existing account:' || chr(10) ||
 '{{loginLink}}'),
('SUBSCRIPTION_EXPIRING', 'IN_APP', 'en', 'Subscription ends in {{days}} day(s)',
 'The {{planName}} subscription of {{tenantName}} ends on {{endDate}}. Contact your Finsure administrator to renew.'),
('SUBSCRIPTION_EXPIRING', 'EMAIL', 'en', 'Your Finsure subscription ends in {{days}} day(s)',
 'Hello {{name}},' || chr(10) || chr(10) ||
 'The {{planName}} subscription of {{tenantName}} ends on {{endDate}}.' || chr(10) ||
 'After that date your data stays available, but changes are not possible until the subscription is renewed.'),
('SUBSCRIPTION_ENDED', 'IN_APP', 'en', 'Subscription ended',
 'The subscription of {{tenantName}} ended on {{endDate}}. Data is read-only until it is renewed.'),
('SUBSCRIPTION_ENDED', 'EMAIL', 'en', 'Your Finsure subscription has ended',
 'Hello {{name}},' || chr(10) || chr(10) ||
 'The subscription of {{tenantName}} ended on {{endDate}}. Your data is read-only until the subscription is renewed.');

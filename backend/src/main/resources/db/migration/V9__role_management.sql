-- =====================================================================
-- V9: Role and permission management (Phase 2)
-- =====================================================================

-- The narrowest role level a permission can be granted at:
--   ORGANIZATION = organization roles only (organization-wide administration)
--   COMPANY      = organization or company roles
--   STORE        = any role
ALTER TABLE permissions
    ADD COLUMN scope_level VARCHAR(20) NOT NULL DEFAULT 'STORE'
        CHECK (scope_level IN ('ORGANIZATION', 'COMPANY', 'STORE'));

UPDATE permissions SET scope_level = 'ORGANIZATION'
WHERE code IN ('ORG_VIEW', 'ORG_MANAGE', 'USER_VIEW', 'USER_MANAGE', 'USER_SESSION_REVOKE',
               'ROLE_VIEW', 'ROLE_MANAGE', 'SUBSCRIPTION_VIEW', 'SUBSCRIPTION_MANAGE');
UPDATE permissions SET scope_level = 'COMPANY'
WHERE code IN ('COMPANY_VIEW', 'COMPANY_MANAGE', 'AUDIT_VIEW');

-- User administration is organization-wide, so these grants had no effect on
-- company/store roles. Remove them to keep system roles consistent with the scope rule.
DELETE FROM role_permissions rp
USING roles r, permissions p
WHERE rp.role_id = r.id AND rp.permission_id = p.id AND r.is_system
  AND r.code IN ('COMPANY_MANAGER', 'STORE_MANAGER') AND p.code = 'USER_VIEW';

-- Self-service password change is recorded in the login audit
ALTER TABLE login_audit_logs DROP CONSTRAINT login_audit_logs_event_type_check;
ALTER TABLE login_audit_logs ADD CONSTRAINT login_audit_logs_event_type_check CHECK (event_type IN (
    'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_REVOKED', 'SESSION_EVICTED',
    'PASSWORD_RESET_REQUESTED', 'PASSWORD_RESET_COMPLETED', 'PASSWORD_CHANGED'));

-- Invitation validity
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('security.invitation_ttl_hours', 'PLATFORM', 'SECURITY', 'Invitation link validity (hours)', NULL, 'INTEGER', NULL, 1, 720,
 NULL, '72', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 55);

INSERT INTO notification_templates (code, channel, locale, subject, body) VALUES
('INVITATION', 'EMAIL', 'en', 'You are invited to {{organizationName}} on Finsure',
 'Hello {{name}},' || chr(10) || chr(10) ||
 '{{inviterName}} invited you to join {{organizationName}} on Finsure as {{roleName}}.' || chr(10) ||
 'Open the link below to accept the invitation:' || chr(10) ||
 '{{acceptLink}}' || chr(10) || chr(10) ||
 'The link expires in {{expiryHours}} hours.');

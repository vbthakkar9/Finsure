-- =====================================================================
-- V10: Configuration engine (Phase 3): module enablement and feature flags
-- =====================================================================

-- Per-organization feature switches. Without a row, feature_definitions.default_enabled applies.
CREATE TABLE organization_features (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    feature_code    VARCHAR(100) NOT NULL REFERENCES feature_definitions (code),
    enabled         BOOLEAN      NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_org_features_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_org_features UNIQUE (organization_id, feature_code)
);
CREATE INDEX ix_org_features_tenant ON organization_features (tenant_id);

-- Turning modules and features on or off for an organization (within the subscription plan).
INSERT INTO permissions (code, name, module_code, category, description, scope_level) VALUES
    ('MODULE_MANAGE', 'Manage modules and features', 'PLATFORM', 'SUBSCRIPTION',
     'Enable or disable modules included in the plan, and optional features', 'ORGANIZATION');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'MODULE_MANAGE'
WHERE r.code IN ('OWNER', 'ORG_ADMIN') AND r.is_system;

-- The audit switch now has an effect: it controls auditing of non-sensitive settings.
UPDATE configuration_definitions
SET description = 'Record changes to non-sensitive settings. Sensitive settings are always audited.'
WHERE config_key = 'audit.configuration_changes_enabled';

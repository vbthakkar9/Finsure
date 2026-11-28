-- =====================================================================
-- V4: Configuration engine, profile settings, module enablement, sequences
--
-- Resolution order for a key (most specific wins):
--   USER (only if definition.user_overridable) -> STORE -> COMPANY
--   -> ORGANIZATION -> PLATFORM value -> definition.default_value
-- A scope is only honoured if it is listed in definition.allowed_scopes.
-- =====================================================================

CREATE TABLE configuration_definitions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    config_key          VARCHAR(150) NOT NULL,
    module_code         VARCHAR(50)  NOT NULL REFERENCES module_definitions (code),
    category            VARCHAR(50)  NOT NULL,
    name                VARCHAR(150) NOT NULL,
    description         VARCHAR(500),
    data_type           VARCHAR(20)  NOT NULL CHECK (data_type IN ('STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'ENUM', 'JSON')),
    allowed_values      JSONB,          -- for ENUM: ["A","B"]
    min_value           NUMERIC(18, 4), -- for INTEGER / DECIMAL
    max_value           NUMERIC(18, 4),
    validation_regex    VARCHAR(300),   -- for STRING
    default_value       JSONB        NOT NULL,
    allowed_scopes      VARCHAR(20)[] NOT NULL,
    user_overridable    BOOLEAN      NOT NULL DEFAULT FALSE,
    is_sensitive        BOOLEAN      NOT NULL DEFAULT FALSE, -- sensitive = value masked in reads, audited
    required_permission VARCHAR(100) NOT NULL DEFAULT 'CONFIG_MANAGE',
    display_order       INTEGER      NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_configuration_definitions_key UNIQUE (config_key),
    CONSTRAINT ck_configuration_definitions_scopes CHECK (
        allowed_scopes <@ ARRAY['PLATFORM', 'ORGANIZATION', 'COMPANY', 'STORE', 'USER']::VARCHAR(20)[]
        AND cardinality(allowed_scopes) > 0),
    CONSTRAINT ck_configuration_definitions_user CHECK (
        NOT user_overridable OR 'USER' = ANY (allowed_scopes))
);
CREATE INDEX ix_configuration_definitions_module ON configuration_definitions (module_code, category);

-- Overrides. PLATFORM rows have tenant_id/scope_id NULL; USER rows use scope_id = user id.
CREATE TABLE configuration_values (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    definition_id UUID        NOT NULL REFERENCES configuration_definitions (id),
    tenant_id     UUID REFERENCES tenants (id),
    scope_type    VARCHAR(20) NOT NULL CHECK (scope_type IN ('PLATFORM', 'ORGANIZATION', 'COMPANY', 'STORE', 'USER')),
    scope_id      UUID,
    value         JSONB       NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by    UUID,
    updated_by    UUID,
    version       BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT ck_configuration_values_scope CHECK (
        (scope_type = 'PLATFORM' AND scope_id IS NULL AND tenant_id IS NULL)
        OR (scope_type = 'USER' AND scope_id IS NOT NULL AND tenant_id IS NULL)
        OR (scope_type IN ('ORGANIZATION', 'COMPANY', 'STORE') AND scope_id IS NOT NULL AND tenant_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_configuration_values_scoped ON configuration_values (definition_id, scope_type, scope_id)
    WHERE scope_id IS NOT NULL;
CREATE UNIQUE INDEX uq_configuration_values_platform ON configuration_values (definition_id)
    WHERE scope_type = 'PLATFORM';
CREATE INDEX ix_configuration_values_scope ON configuration_values (scope_type, scope_id);
CREATE INDEX ix_configuration_values_tenant ON configuration_values (tenant_id);

-- ---------------------------------------------------------------------
-- Profile settings: structured, non-inherited identity data used on
-- documents (address, contact, branding). Behavioural settings live in
-- the configuration engine above.
-- ---------------------------------------------------------------------
CREATE TABLE tenant_settings (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          UUID         NOT NULL REFERENCES tenants (id),
    billing_contact    VARCHAR(150),
    billing_email      VARCHAR(254),
    billing_phone      VARCHAR(20),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by         UUID,
    updated_by         UUID,
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_tenant_settings_tenant UNIQUE (tenant_id)
);

CREATE TABLE organization_settings (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    display_name    VARCHAR(200),
    email           VARCHAR(254),
    phone           VARCHAR(20),
    website         VARCHAR(200),
    address_line1   VARCHAR(200),
    address_line2   VARCHAR(200),
    city            VARCHAR(100),
    state_code      VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode         VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    country_code    VARCHAR(2)   NOT NULL DEFAULT 'IN',
    logo_attachment_id UUID,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_org_settings_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_org_settings_org UNIQUE (organization_id)
);

CREATE TABLE company_settings (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id            UUID         NOT NULL,
    company_id           UUID         NOT NULL,
    email                VARCHAR(254),
    phone                VARCHAR(20),
    address_line1        VARCHAR(200),
    address_line2        VARCHAR(200),
    city                 VARCHAR(100),
    state_code           VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode              VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    country_code         VARCHAR(2)   NOT NULL DEFAULT 'IN',
    invoice_terms        TEXT,
    logo_attachment_id   UUID,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by           UUID,
    updated_by           UUID,
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_company_settings_company FOREIGN KEY (company_id, tenant_id) REFERENCES companies (id, tenant_id),
    CONSTRAINT uq_company_settings_company UNIQUE (company_id)
);

CREATE TABLE store_settings (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    store_id        UUID         NOT NULL,
    receipt_header  TEXT,
    receipt_footer  TEXT,
    pharmacist_name VARCHAR(150),
    pharmacist_registration_number VARCHAR(100),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_store_settings_store FOREIGN KEY (store_id, tenant_id) REFERENCES stores (id, tenant_id),
    CONSTRAINT uq_store_settings_store UNIQUE (store_id)
);

-- Modules enabled for an organization (driven by subscription; HMS later).
CREATE TABLE organization_modules (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID        NOT NULL,
    organization_id UUID        NOT NULL,
    module_code     VARCHAR(50) NOT NULL REFERENCES module_definitions (code),
    enabled         BOOLEAN     NOT NULL DEFAULT TRUE,
    enabled_at      TIMESTAMPTZ,
    disabled_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT fk_org_modules_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_org_modules UNIQUE (organization_id, module_code)
);

-- Gap-free document numbering. Rows are locked with SELECT ... FOR UPDATE.
CREATE TABLE number_sequences (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID        NOT NULL REFERENCES tenants (id),
    sequence_key   VARCHAR(50) NOT NULL,
    scope_type     VARCHAR(20) NOT NULL CHECK (scope_type IN ('ORGANIZATION', 'COMPANY', 'STORE', 'GST_REGISTRATION')),
    scope_id       UUID        NOT NULL,
    period_key     VARCHAR(10) NOT NULL DEFAULT 'ALL', -- e.g. financial year '2026-27' or 'ALL'
    prefix         VARCHAR(20) NOT NULL DEFAULT '',
    padding        INTEGER     NOT NULL DEFAULT 1 CHECK (padding BETWEEN 1 AND 12),
    next_value     BIGINT      NOT NULL DEFAULT 1 CHECK (next_value > 0),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    version        BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uq_number_sequences UNIQUE (tenant_id, sequence_key, scope_type, scope_id, period_key)
);

-- =====================================================================
-- V1: Extensions and SaaS platform tables (tenants, modules, plans)
-- =====================================================================
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Tenant = a SaaS customer account. Owns one or more organizations.
CREATE TABLE tenants (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code        VARCHAR(64)  NOT NULL,
    name        VARCHAR(200) NOT NULL,
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
                CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by  UUID,
    updated_by  UUID,
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_tenants_code UNIQUE (code)
);

-- Product modules (PLATFORM, PHARMACY, ACCOUNTING, HOSPITAL, LABORATORY ...).
CREATE TABLE module_definitions (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code          VARCHAR(50)  NOT NULL,
    name          VARCHAR(100) NOT NULL,
    description   VARCHAR(500),
    is_available  BOOLEAN      NOT NULL DEFAULT TRUE,  -- false = planned, cannot be enabled yet
    is_core       BOOLEAN      NOT NULL DEFAULT FALSE, -- core modules are always enabled
    display_order INTEGER      NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_module_definitions_code UNIQUE (code)
);

-- Fine-grained feature flags inside a module.
CREATE TABLE feature_definitions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    module_code     VARCHAR(50)  NOT NULL REFERENCES module_definitions (code),
    code            VARCHAR(100) NOT NULL,
    name            VARCHAR(150) NOT NULL,
    description     VARCHAR(500),
    default_enabled BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_feature_definitions_code UNIQUE (code)
);
CREATE INDEX ix_feature_definitions_module ON feature_definitions (module_code);

-- Subscription plans. NULL limit = unlimited.
CREATE TABLE subscription_plans (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code              VARCHAR(50)    NOT NULL,
    name              VARCHAR(100)   NOT NULL,
    description       VARCHAR(500),
    max_organizations INTEGER CHECK (max_organizations IS NULL OR max_organizations > 0),
    max_companies     INTEGER CHECK (max_companies IS NULL OR max_companies > 0),
    max_stores        INTEGER CHECK (max_stores IS NULL OR max_stores > 0),
    max_users         INTEGER CHECK (max_users IS NULL OR max_users > 0),
    storage_limit_mb  INTEGER CHECK (storage_limit_mb IS NULL OR storage_limit_mb > 0),
    price             NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (price >= 0),
    currency_code     VARCHAR(3)     NOT NULL DEFAULT 'INR',
    billing_period    VARCHAR(20)    NOT NULL DEFAULT 'MONTHLY'
                      CHECK (billing_period IN ('MONTHLY', 'QUARTERLY', 'YEARLY', 'TRIAL')),
    trial_days        INTEGER CHECK (trial_days IS NULL OR trial_days > 0),
    is_default_trial  BOOLEAN        NOT NULL DEFAULT FALSE,
    is_active         BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by        UUID,
    updated_by        UUID,
    version           BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_subscription_plans_code UNIQUE (code)
);
-- At most one default trial plan.
CREATE UNIQUE INDEX uq_subscription_plans_default_trial ON subscription_plans (is_default_trial) WHERE is_default_trial;

CREATE TABLE subscription_plan_modules (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id     UUID        NOT NULL REFERENCES subscription_plans (id) ON DELETE CASCADE,
    module_code VARCHAR(50) NOT NULL REFERENCES module_definitions (code),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_subscription_plan_modules UNIQUE (plan_id, module_code)
);

CREATE TABLE tenant_subscriptions (
    id                         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id                  UUID        NOT NULL REFERENCES tenants (id),
    plan_id                    UUID        NOT NULL REFERENCES subscription_plans (id),
    status                     VARCHAR(20) NOT NULL
                               CHECK (status IN ('TRIAL', 'ACTIVE', 'PAST_DUE', 'EXPIRED', 'CANCELLED')),
    starts_at                  TIMESTAMPTZ NOT NULL,
    ends_at                    TIMESTAMPTZ,
    -- Per-tenant overrides of plan limits (NULL = use plan value).
    override_max_organizations INTEGER,
    override_max_companies     INTEGER,
    override_max_stores        INTEGER,
    override_max_users         INTEGER,
    override_storage_limit_mb  INTEGER,
    created_at                 TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                 TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by                 UUID,
    updated_by                 UUID,
    version                    BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT ck_tenant_subscriptions_period CHECK (ends_at IS NULL OR ends_at > starts_at)
);
CREATE INDEX ix_tenant_subscriptions_tenant ON tenant_subscriptions (tenant_id);
-- One current (trial/active/past-due) subscription per tenant.
CREATE UNIQUE INDEX uq_tenant_subscriptions_current ON tenant_subscriptions (tenant_id)
    WHERE status IN ('TRIAL', 'ACTIVE', 'PAST_DUE');

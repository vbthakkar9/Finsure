-- =====================================================================
-- V1: SaaS platform: tenants, modules, plans, subscription periods and payments
-- =====================================================================
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Tenant = a SaaS customer account (subscription and billing). Exactly one organization per tenant.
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

-- Product modules (PLATFORM core, PHARMACY, ACCOUNTING). Later modules add their own rows.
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

-- Subscription plans, managed by platform administrators. NULL limit = unlimited.
CREATE TABLE subscription_plans (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code             VARCHAR(50)    NOT NULL,
    name             VARCHAR(100)   NOT NULL,
    description      VARCHAR(500),
    max_stores       INTEGER CHECK (max_stores IS NULL OR max_stores > 0),
    max_users        INTEGER CHECK (max_users IS NULL OR max_users > 0),
    storage_limit_mb INTEGER CHECK (storage_limit_mb IS NULL OR storage_limit_mb > 0),
    price            NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (price >= 0),
    currency_code    VARCHAR(3)     NOT NULL DEFAULT 'INR',
    billing_period   VARCHAR(20)    NOT NULL DEFAULT 'YEARLY'
                     CHECK (billing_period IN ('MONTHLY', 'QUARTERLY', 'YEARLY')),
    is_active        BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by       UUID,
    updated_by       UUID,
    version          BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_subscription_plans_code UNIQUE (code)
);

CREATE TABLE subscription_plan_modules (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id     UUID        NOT NULL REFERENCES subscription_plans (id) ON DELETE CASCADE,
    module_code VARCHAR(50) NOT NULL REFERENCES module_definitions (code),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_subscription_plan_modules UNIQUE (plan_id, module_code)
);

-- Subscription periods of a tenant (history). The period covering now with an active status is
-- the current one; without it the tenant is read-only. Overlaps are prevented by the
-- application under a lock on the tenant row.
CREATE TABLE tenant_subscriptions (
    id                        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id                 UUID        NOT NULL REFERENCES tenants (id),
    plan_id                   UUID        NOT NULL REFERENCES subscription_plans (id),
    status                    VARCHAR(20) NOT NULL
                              CHECK (status IN ('TRIAL', 'ACTIVE', 'PAST_DUE', 'EXPIRED', 'CANCELLED')),
    starts_at                 TIMESTAMPTZ NOT NULL,
    ends_at                   TIMESTAMPTZ,
    -- Per-tenant overrides of plan limits (NULL = use plan value).
    override_max_stores       INTEGER,
    override_max_users        INTEGER,
    override_storage_limit_mb INTEGER,
    notes                     VARCHAR(1000),
    created_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by                UUID,
    updated_by                UUID,
    version                   BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT ck_tenant_subscriptions_period CHECK (ends_at IS NULL OR ends_at > starts_at)
);
CREATE INDEX ix_tenant_subscriptions_tenant_period ON tenant_subscriptions (tenant_id, starts_at, ends_at);

-- Payments recorded by platform administrators (no payment gateway). Append-only.
CREATE TABLE subscription_payments (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id              UUID           NOT NULL REFERENCES tenants (id),
    tenant_subscription_id UUID           NOT NULL REFERENCES tenant_subscriptions (id),
    amount                 NUMERIC(18, 2) NOT NULL CHECK (amount >= 0),
    currency_code          VARCHAR(3)     NOT NULL DEFAULT 'INR',
    paid_on                DATE           NOT NULL,
    method                 VARCHAR(20)    NOT NULL
                           CHECK (method IN ('UPI', 'BANK_TRANSFER', 'CASH', 'CHEQUE', 'CARD', 'OTHER')),
    reference              VARCHAR(100),
    notes                  VARCHAR(1000),
    recorded_by            UUID           NOT NULL,
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT now()
);
CREATE INDEX ix_subscription_payments_tenant ON subscription_payments (tenant_id, paid_on DESC);
CREATE INDEX ix_subscription_payments_subscription ON subscription_payments (tenant_subscription_id);

CREATE FUNCTION fn_subscription_payments_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'subscription_payments is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER trg_subscription_payments_immutable
    BEFORE UPDATE OR DELETE ON subscription_payments
    FOR EACH ROW EXECUTE FUNCTION fn_subscription_payments_immutable();

-- Renewal reminders already sent (days_before = 0 means "the period has ended").
CREATE TABLE subscription_reminders (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_subscription_id UUID        NOT NULL REFERENCES tenant_subscriptions (id),
    days_before            INTEGER     NOT NULL CHECK (days_before >= 0),
    sent_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_subscription_reminders UNIQUE (tenant_subscription_id, days_before)
);

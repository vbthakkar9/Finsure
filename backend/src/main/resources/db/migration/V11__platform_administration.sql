-- =====================================================================
-- V11: Platform administration (super admin): tenants created by platform
-- administrators, manual subscription renewals and payments, reminders,
-- account setup links, read-only mode after a subscription ends.
-- =====================================================================

-- No more automatic trials: tenants are created by platform administrators with a plan and period.
-- The TRIAL plan stays so that existing tenants keep their current period until it ends.
UPDATE subscription_plans SET is_default_trial = FALSE WHERE is_default_trial;

-- A tenant now has a history of periods (renewals start when the previous one ends), so more than
-- one row can carry an active status. Overlaps are prevented by SubscriptionService.createPeriod
-- under a lock on the tenant row.
DROP INDEX uq_tenant_subscriptions_current;
ALTER TABLE tenant_subscriptions ADD COLUMN notes VARCHAR(1000);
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
    recorded_by            UUID           NOT NULL REFERENCES users (id),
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

-- "Set your password" links for owners created by a platform administrator.
CREATE TABLE account_setup_tokens (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID        NOT NULL REFERENCES users (id),
    tenant_id   UUID REFERENCES tenants (id),
    token_hash  VARCHAR(64) NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_by  UUID,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_account_setup_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX ix_account_setup_tokens_user ON account_setup_tokens (user_id);

-- Read-only permissions stay effective after a subscription ends; all others need an active one.
ALTER TABLE permissions ADD COLUMN is_read_only BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE permissions SET is_read_only = TRUE
WHERE code IN ('ORG_VIEW', 'COMPANY_VIEW', 'STORE_VIEW', 'USER_VIEW', 'ROLE_VIEW', 'CONFIG_VIEW', 'USER_SESSION_REVOKE',
               'DASHBOARD_VIEW', 'AUDIT_VIEW', 'SUBSCRIPTION_VIEW');

ALTER TABLE login_audit_logs DROP CONSTRAINT login_audit_logs_event_type_check;
ALTER TABLE login_audit_logs ADD CONSTRAINT login_audit_logs_event_type_check CHECK (event_type IN (
    'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_REVOKED', 'SESSION_EVICTED',
    'PASSWORD_RESET_REQUESTED', 'PASSWORD_RESET_COMPLETED', 'PASSWORD_CHANGED', 'ACCOUNT_SETUP_COMPLETED'));

INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('security.account_setup_ttl_hours', 'PLATFORM', 'SECURITY', 'Account setup link validity (hours)',
 'How long a new owner''s set-password link stays valid', 'INTEGER', NULL, 1, 720,
 NULL, '72', ARRAY['PLATFORM'], FALSE, TRUE, 'CONFIG_MANAGE', 56),
('subscription.reminder_days', 'PLATFORM', 'SUBSCRIPTION', 'Renewal reminder days',
 'Days before the end of a subscription on which owners are reminded, e.g. [15, 7, 1]', 'JSON', NULL, NULL, NULL,
 NULL, '[15, 7, 1]', ARRAY['PLATFORM'], FALSE, FALSE, 'CONFIG_MANAGE', 10);

INSERT INTO notification_templates (code, channel, locale, subject, body) VALUES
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

-- =====================================================================
-- V2: Identity and security (users, roles, permissions, login audit)
-- Users are global identities: one user can belong to many organizations
-- (even across tenants) through the membership tables defined in V3.
-- =====================================================================
CREATE TABLE users (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email               VARCHAR(254) NOT NULL,
    password_hash       VARCHAR(100) NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
                        CHECK (status IN ('ACTIVE', 'INACTIVE', 'LOCKED', 'PENDING')),
    is_platform_admin   BOOLEAN      NOT NULL DEFAULT FALSE,
    last_login_at       TIMESTAMPTZ,
    password_changed_at TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by          UUID,
    updated_by          UUID,
    version             BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uq_users_email_lower ON users (lower(email));

CREATE TABLE user_profiles (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    full_name  VARCHAR(150) NOT NULL,
    mobile     VARCHAR(20),
    locale     VARCHAR(10),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by UUID,
    updated_by UUID,
    version    BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_user_profiles_user UNIQUE (user_id)
);

-- Permission catalogue. module_code enables module-specific permissions
-- (pharmacy, accounting, future hospital ...) under one authorization engine.
CREATE TABLE permissions (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code        VARCHAR(100) NOT NULL,
    name        VARCHAR(150) NOT NULL,
    description VARCHAR(500),
    module_code VARCHAR(50)  NOT NULL REFERENCES module_definitions (code),
    category    VARCHAR(50)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_permissions_code UNIQUE (code)
);
CREATE INDEX ix_permissions_module ON permissions (module_code);

-- Roles. tenant_id/organization_id NULL = system role template (read-only for tenants).
-- scope_level = the level at which the role may be assigned.
CREATE TABLE roles (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID REFERENCES tenants (id),
    organization_id UUID, -- FK added in V3
    code            VARCHAR(50)  NOT NULL,
    name            VARCHAR(100) NOT NULL,
    description     VARCHAR(500),
    scope_level     VARCHAR(20)  NOT NULL CHECK (scope_level IN ('ORGANIZATION', 'COMPANY', 'STORE')),
    is_system       BOOLEAN      NOT NULL DEFAULT FALSE,
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_roles_system_scope CHECK (
        (is_system AND tenant_id IS NULL AND organization_id IS NULL)
        OR (NOT is_system AND tenant_id IS NOT NULL AND organization_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_roles_system_code ON roles (code) WHERE organization_id IS NULL;
CREATE UNIQUE INDEX uq_roles_org_code ON roles (organization_id, code) WHERE organization_id IS NOT NULL;
CREATE INDEX ix_roles_tenant ON roles (tenant_id);

CREATE TABLE role_permissions (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    role_id       UUID        NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_id UUID        NOT NULL REFERENCES permissions (id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by    UUID,
    CONSTRAINT uq_role_permissions UNIQUE (role_id, permission_id)
);
CREATE INDEX ix_role_permissions_permission ON role_permissions (permission_id);

-- Single-use password reset tokens. Only a SHA-256 hash of the token is stored.
CREATE TABLE password_reset_tokens (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash   VARCHAR(64) NOT NULL,
    expires_at   TIMESTAMPTZ NOT NULL,
    used_at      TIMESTAMPTZ,
    requested_ip VARCHAR(45),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_password_reset_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX ix_password_reset_tokens_user ON password_reset_tokens (user_id);

CREATE TABLE login_audit_logs (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        UUID REFERENCES users (id) ON DELETE SET NULL,
    email          VARCHAR(254),
    event_type     VARCHAR(40) NOT NULL CHECK (event_type IN (
                       'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_REVOKED',
                       'SESSION_EVICTED', 'PASSWORD_RESET_REQUESTED', 'PASSWORD_RESET_COMPLETED')),
    failure_reason VARCHAR(100),
    session_ref    VARCHAR(64), -- SHA-256 handle of the session id, never the raw id
    ip_address     VARCHAR(45),
    user_agent     VARCHAR(500),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_audit_logs_user ON login_audit_logs (user_id, created_at DESC);
CREATE INDEX ix_login_audit_logs_created ON login_audit_logs (created_at DESC);

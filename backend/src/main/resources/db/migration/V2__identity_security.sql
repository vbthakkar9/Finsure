-- =====================================================================
-- V2: Identity and security (users, built-in roles, permissions, tokens, login audit)
-- Users are global identities: one user can work for several businesses (tenants)
-- through the membership tables defined in V3.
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

-- Permission catalogue. module_code ties module-specific permissions (pharmacy, accounting ...)
-- to module enablement. scope_level = the narrowest role level that may hold the permission.
-- is_read_only permissions stay effective when the tenant's subscription has ended.
CREATE TABLE permissions (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code         VARCHAR(100) NOT NULL,
    name         VARCHAR(150) NOT NULL,
    description  VARCHAR(500),
    module_code  VARCHAR(50)  NOT NULL REFERENCES module_definitions (code),
    category     VARCHAR(50)  NOT NULL,
    scope_level  VARCHAR(20)  NOT NULL DEFAULT 'STORE' CHECK (scope_level IN ('ORGANIZATION', 'STORE')),
    is_read_only BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_permissions_code UNIQUE (code)
);
CREATE INDEX ix_permissions_module ON permissions (module_code);

-- Built-in roles (the same for every organization). scope_level = where the role is assigned.
CREATE TABLE roles (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code        VARCHAR(50)  NOT NULL,
    name        VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    scope_level VARCHAR(20)  NOT NULL CHECK (scope_level IN ('ORGANIZATION', 'STORE')),
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    sort_order  INTEGER      NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_roles_code UNIQUE (code)
);

CREATE TABLE role_permissions (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    role_id       UUID        NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_id UUID        NOT NULL REFERENCES permissions (id),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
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

CREATE TABLE login_audit_logs (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        UUID REFERENCES users (id) ON DELETE SET NULL,
    email          VARCHAR(254),
    event_type     VARCHAR(40) NOT NULL CHECK (event_type IN (
                       'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_REVOKED', 'SESSION_EVICTED',
                       'PASSWORD_RESET_REQUESTED', 'PASSWORD_RESET_COMPLETED', 'PASSWORD_CHANGED',
                       'ACCOUNT_SETUP_COMPLETED')),
    failure_reason VARCHAR(100),
    session_ref    VARCHAR(64), -- SHA-256 handle of the session id, never the raw id
    ip_address     VARCHAR(45),
    user_agent     VARCHAR(500),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_login_audit_logs_user ON login_audit_logs (user_id, created_at DESC);
CREATE INDEX ix_login_audit_logs_created ON login_audit_logs (created_at DESC);

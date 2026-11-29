-- =====================================================================
-- V8: Organization invitations (Phase 2: user management)
-- =====================================================================
-- An invitation carries one initial role at organization, company or store scope.
-- Only a SHA-256 hash of the single-use token is stored. The user account is created
-- (or the existing account linked) when the invitation is accepted.

CREATE TABLE organization_invitations (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID         NOT NULL,
    organization_id  UUID         NOT NULL,
    email            VARCHAR(254) NOT NULL,
    full_name        VARCHAR(200),
    token_hash       VARCHAR(64)  NOT NULL,
    role_id          UUID         NOT NULL REFERENCES roles (id),
    scope_type       VARCHAR(20)  NOT NULL CHECK (scope_type IN ('ORGANIZATION', 'COMPANY', 'STORE')),
    scope_id         UUID,
    status           VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
                     CHECK (status IN ('PENDING', 'ACCEPTED', 'CANCELLED', 'EXPIRED')),
    expires_at       TIMESTAMPTZ  NOT NULL,
    invited_by       UUID         NOT NULL REFERENCES users (id),
    accepted_user_id UUID REFERENCES users (id),
    accepted_at      TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by       UUID,
    updated_by       UUID,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_invitations_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_invitations_token UNIQUE (token_hash),
    CONSTRAINT ck_invitations_scope CHECK ((scope_type = 'ORGANIZATION') = (scope_id IS NULL))
);
CREATE UNIQUE INDEX uq_invitations_pending_email ON organization_invitations (organization_id, lower(email))
    WHERE status = 'PENDING';
CREATE INDEX ix_invitations_tenant ON organization_invitations (tenant_id);
CREATE INDEX ix_invitations_org_status ON organization_invitations (organization_id, status);
CREATE INDEX ix_invitations_role ON organization_invitations (role_id);

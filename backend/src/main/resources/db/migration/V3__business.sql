-- =====================================================================
-- V3: Business structure
--   tenant (1) -> organization (1) -> stores (n)
-- The organization is the business and the legal entity: name, PAN and GST registrations
-- (one per state). Each store belongs to the organization and uses the GST registration of
-- its state. Memberships and role assignments exist at organization and store level.
--
-- Integrity: child rows carry tenant_id; composite foreign keys to (id, tenant_id) /
-- (id, organization_id) guarantee that a child can never point to another tenant's parent.
-- =====================================================================

CREATE TABLE organizations (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          UUID         NOT NULL REFERENCES tenants (id),
    name               VARCHAR(200) NOT NULL,
    legal_name         VARCHAR(200),
    pan                VARCHAR(10) CHECK (pan IS NULL OR pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    business_type      VARCHAR(30)  NOT NULL DEFAULT 'PROPRIETORSHIP' CHECK (business_type IN (
                           'PROPRIETORSHIP', 'PARTNERSHIP', 'LLP', 'PRIVATE_LIMITED', 'PUBLIC_LIMITED', 'TRUST', 'OTHER')),
    email              VARCHAR(254),
    phone              VARCHAR(20),
    website            VARCHAR(200),
    address_line1      VARCHAR(200),
    address_line2      VARCHAR(200),
    city               VARCHAR(100),
    state_code         VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode            VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    country_code       VARCHAR(2)   NOT NULL DEFAULT 'IN',
    invoice_terms      TEXT,
    logo_attachment_id UUID,
    status             VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    owner_user_id      UUID         NOT NULL REFERENCES users (id),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by         UUID,
    updated_by         UUID,
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_organizations_tenant UNIQUE (tenant_id),
    CONSTRAINT uq_organizations_id_tenant UNIQUE (id, tenant_id)
);
CREATE INDEX ix_organizations_owner ON organizations (owner_user_id);

-- GST registrations of the organization: same PAN, one per state.
CREATE TABLE organization_gst_registrations (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         UUID        NOT NULL,
    organization_id   UUID        NOT NULL,
    gstin             VARCHAR(15) NOT NULL CHECK (gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$'),
    state_code        VARCHAR(2)  NOT NULL CHECK (state_code ~ '^[0-9]{2}$'),
    legal_name        VARCHAR(200),
    trade_name        VARCHAR(200),
    registration_type VARCHAR(20) NOT NULL DEFAULT 'REGULAR' CHECK (registration_type IN ('REGULAR', 'COMPOSITION')),
    effective_from    DATE,
    effective_to      DATE,
    is_primary        BOOLEAN     NOT NULL DEFAULT FALSE,
    status            VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by        UUID,
    updated_by        UUID,
    version           BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT fk_gst_reg_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT ck_gst_reg_state CHECK (substring(gstin FROM 1 FOR 2) = state_code),
    CONSTRAINT ck_gst_reg_period CHECK (effective_to IS NULL OR effective_from IS NULL OR effective_to >= effective_from),
    CONSTRAINT uq_gst_reg_gstin UNIQUE (gstin),
    CONSTRAINT uq_gst_reg_id_org UNIQUE (id, organization_id)
);
CREATE UNIQUE INDEX uq_gst_reg_primary ON organization_gst_registrations (organization_id) WHERE is_primary;
CREATE UNIQUE INDEX uq_gst_reg_org_state ON organization_gst_registrations (organization_id, state_code) WHERE status = 'ACTIVE';

CREATE TABLE organization_members (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID        NOT NULL,
    organization_id UUID        NOT NULL,
    user_id         UUID        NOT NULL REFERENCES users (id),
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INVITED', 'SUSPENDED', 'REMOVED')),
    is_owner        BOOLEAN     NOT NULL DEFAULT FALSE,
    joined_at       TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT fk_org_members_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_org_members UNIQUE (organization_id, user_id)
);
CREATE INDEX ix_org_members_user ON organization_members (user_id);
CREATE INDEX ix_org_members_tenant ON organization_members (tenant_id);

-- Pharmacy store (point of sale and stock location).
CREATE TABLE stores (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID         NOT NULL,
    organization_id     UUID         NOT NULL,
    gst_registration_id UUID,
    code                VARCHAR(30)  NOT NULL,
    name                VARCHAR(200) NOT NULL,
    store_type          VARCHAR(30)  NOT NULL DEFAULT 'RETAIL' CHECK (store_type IN ('RETAIL', 'WHOLESALE')),
    drug_license_number VARCHAR(100),
    phone               VARCHAR(20),
    email               VARCHAR(254),
    address_line1       VARCHAR(200),
    address_line2       VARCHAR(200),
    city                VARCHAR(100),
    district            VARCHAR(100),
    state_code          VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode             VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    country_code        VARCHAR(2)   NOT NULL DEFAULT 'IN',
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by          UUID,
    updated_by          UUID,
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_stores_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_stores_gst_reg FOREIGN KEY (gst_registration_id, organization_id)
        REFERENCES organization_gst_registrations (id, organization_id),
    CONSTRAINT uq_stores_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_stores_id_tenant UNIQUE (id, tenant_id)
);
CREATE INDEX ix_stores_tenant ON stores (tenant_id);
CREATE INDEX ix_stores_org ON stores (organization_id);

CREATE TABLE store_members (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL,
    store_id   UUID        NOT NULL,
    user_id    UUID        NOT NULL REFERENCES users (id),
    status     VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'REMOVED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID,
    updated_by UUID,
    version    BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT fk_store_members_store FOREIGN KEY (store_id, tenant_id) REFERENCES stores (id, tenant_id),
    CONSTRAINT uq_store_members UNIQUE (store_id, user_id)
);
CREATE INDEX ix_store_members_user ON store_members (user_id);

-- ---------------------------------------------------------------------
-- Role assignments. Effective permissions for a request are the union of the
-- organization roles and, for a selected store, the roles on that store.
-- ---------------------------------------------------------------------
CREATE TABLE user_roles (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID        NOT NULL,
    organization_id UUID        NOT NULL,
    user_id         UUID        NOT NULL REFERENCES users (id),
    role_id         UUID        NOT NULL REFERENCES roles (id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      UUID,
    CONSTRAINT fk_user_roles_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_user_roles UNIQUE (organization_id, user_id, role_id)
);
CREATE INDEX ix_user_roles_user ON user_roles (user_id, organization_id);
CREATE INDEX ix_user_roles_role ON user_roles (role_id);

CREATE TABLE user_store_roles (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL,
    store_id   UUID        NOT NULL,
    user_id    UUID        NOT NULL REFERENCES users (id),
    role_id    UUID        NOT NULL REFERENCES roles (id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID,
    CONSTRAINT fk_user_store_roles_store FOREIGN KEY (store_id, tenant_id) REFERENCES stores (id, tenant_id),
    CONSTRAINT uq_user_store_roles UNIQUE (store_id, user_id, role_id)
);
CREATE INDEX ix_user_store_roles_user ON user_store_roles (user_id, store_id);
CREATE INDEX ix_user_store_roles_role ON user_store_roles (role_id);

-- Invitations carry one initial role at organization or store level. Only a SHA-256 hash of the
-- single-use token is stored; the account is created (or linked) when the invitation is accepted.
CREATE TABLE organization_invitations (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID         NOT NULL,
    organization_id  UUID         NOT NULL,
    email            VARCHAR(254) NOT NULL,
    full_name        VARCHAR(200),
    token_hash       VARCHAR(64)  NOT NULL,
    role_id          UUID         NOT NULL REFERENCES roles (id),
    scope_type       VARCHAR(20)  NOT NULL CHECK (scope_type IN ('ORGANIZATION', 'STORE')),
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

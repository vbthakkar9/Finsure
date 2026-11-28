-- =====================================================================
-- V3: Business hierarchy
--   tenant -> organization -> company -> (gst registrations, stores)
--   store -> branches (optional), warehouses (optional)
-- plus memberships and scoped role assignments.
--
-- Integrity: child rows carry tenant_id (and organization_id where it is
-- filtered on frequently). Composite foreign keys to (id, tenant_id) /
-- (id, organization_id) guarantee that a child can never point to a
-- parent in a different tenant or organization.
-- =====================================================================

CREATE TABLE organizations (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID         NOT NULL REFERENCES tenants (id),
    name          VARCHAR(200) NOT NULL,
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    owner_user_id UUID         NOT NULL REFERENCES users (id),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by    UUID,
    updated_by    UUID,
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_organizations_id_tenant UNIQUE (id, tenant_id)
);
CREATE INDEX ix_organizations_tenant ON organizations (tenant_id);
CREATE INDEX ix_organizations_owner ON organizations (owner_user_id);

ALTER TABLE roles
    ADD CONSTRAINT fk_roles_organization FOREIGN KEY (organization_id, tenant_id)
        REFERENCES organizations (id, tenant_id);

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

-- Company = legal entity (PAN holder). Holds GST registrations and stores.
CREATE TABLE companies (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    name            VARCHAR(200) NOT NULL,
    legal_name      VARCHAR(200),
    pan             VARCHAR(10) CHECK (pan IS NULL OR pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    business_type   VARCHAR(30) NOT NULL DEFAULT 'PROPRIETORSHIP' CHECK (business_type IN (
                        'PROPRIETORSHIP', 'PARTNERSHIP', 'LLP', 'PRIVATE_LIMITED', 'PUBLIC_LIMITED', 'TRUST', 'OTHER')),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_companies_org FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_companies_id_org UNIQUE (id, organization_id),
    CONSTRAINT uq_companies_id_tenant UNIQUE (id, tenant_id)
);
CREATE UNIQUE INDEX uq_companies_org_name ON companies (organization_id, lower(name));
CREATE INDEX ix_companies_tenant ON companies (tenant_id);

-- A company may hold several GST registrations (one per state / business vertical).
CREATE TABLE company_gst_registrations (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         UUID        NOT NULL,
    company_id        UUID        NOT NULL,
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
    CONSTRAINT fk_gst_reg_company FOREIGN KEY (company_id, tenant_id) REFERENCES companies (id, tenant_id),
    CONSTRAINT ck_gst_reg_state CHECK (substring(gstin FROM 1 FOR 2) = state_code),
    CONSTRAINT ck_gst_reg_period CHECK (effective_to IS NULL OR effective_from IS NULL OR effective_to >= effective_from),
    CONSTRAINT uq_gst_reg_tenant_gstin UNIQUE (tenant_id, gstin),
    CONSTRAINT uq_gst_reg_id_company UNIQUE (id, company_id)
);
CREATE INDEX ix_gst_reg_company ON company_gst_registrations (company_id);
CREATE UNIQUE INDEX uq_gst_reg_primary ON company_gst_registrations (company_id) WHERE is_primary;

CREATE TABLE company_members (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL,
    company_id UUID        NOT NULL,
    user_id    UUID        NOT NULL REFERENCES users (id),
    status     VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'REMOVED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID,
    updated_by UUID,
    version    BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT fk_company_members_company FOREIGN KEY (company_id, tenant_id) REFERENCES companies (id, tenant_id),
    CONSTRAINT uq_company_members UNIQUE (company_id, user_id)
);
CREATE INDEX ix_company_members_user ON company_members (user_id);

-- Pharmacy store (point of sale). Without warehouses the store itself is the stock location.
CREATE TABLE stores (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID         NOT NULL,
    organization_id     UUID         NOT NULL,
    company_id          UUID         NOT NULL,
    gst_registration_id UUID,
    code                VARCHAR(30)  NOT NULL,
    name                VARCHAR(200) NOT NULL,
    store_type          VARCHAR(30)  NOT NULL DEFAULT 'RETAIL' CHECK (store_type IN ('RETAIL', 'WHOLESALE', 'HOSPITAL_PHARMACY')),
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
    warehouse_enabled   BOOLEAN      NOT NULL DEFAULT FALSE,
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by          UUID,
    updated_by          UUID,
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_stores_company_org FOREIGN KEY (company_id, organization_id) REFERENCES companies (id, organization_id),
    CONSTRAINT fk_stores_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_stores_gst_reg FOREIGN KEY (gst_registration_id, company_id) REFERENCES company_gst_registrations (id, company_id),
    CONSTRAINT uq_stores_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_stores_id_tenant UNIQUE (id, tenant_id)
);
CREATE INDEX ix_stores_tenant ON stores (tenant_id);
CREATE INDEX ix_stores_company ON stores (company_id);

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

-- Optional branches (counters / satellite outlets) of a store.
CREATE TABLE branches (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID         NOT NULL,
    store_id      UUID         NOT NULL,
    code          VARCHAR(30)  NOT NULL,
    name          VARCHAR(200) NOT NULL,
    address_line1 VARCHAR(200),
    city          VARCHAR(100),
    state_code    VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode       VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by    UUID,
    updated_by    UUID,
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_branches_store FOREIGN KEY (store_id, tenant_id) REFERENCES stores (id, tenant_id),
    CONSTRAINT uq_branches_store_code UNIQUE (store_id, code)
);
CREATE INDEX ix_branches_tenant ON branches (tenant_id);

-- Optional warehouses / stock locations attached to a store.
CREATE TABLE warehouses (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID         NOT NULL,
    store_id      UUID         NOT NULL,
    code          VARCHAR(30)  NOT NULL,
    name          VARCHAR(200) NOT NULL,
    address_line1 VARCHAR(200),
    city          VARCHAR(100),
    is_default    BOOLEAN      NOT NULL DEFAULT FALSE,
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by    UUID,
    updated_by    UUID,
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_warehouses_store FOREIGN KEY (store_id, tenant_id) REFERENCES stores (id, tenant_id),
    CONSTRAINT uq_warehouses_store_code UNIQUE (store_id, code)
);
CREATE INDEX ix_warehouses_tenant ON warehouses (tenant_id);
CREATE UNIQUE INDEX uq_warehouses_default ON warehouses (store_id) WHERE is_default;

-- ---------------------------------------------------------------------
-- Scoped role assignments. Effective permissions for a request are the
-- union of: organization roles + roles on the store's company + store roles.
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

CREATE TABLE user_company_roles (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL,
    company_id UUID        NOT NULL,
    user_id    UUID        NOT NULL REFERENCES users (id),
    role_id    UUID        NOT NULL REFERENCES roles (id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID,
    CONSTRAINT fk_user_company_roles_company FOREIGN KEY (company_id, tenant_id) REFERENCES companies (id, tenant_id),
    CONSTRAINT uq_user_company_roles UNIQUE (company_id, user_id, role_id)
);
CREATE INDEX ix_user_company_roles_user ON user_company_roles (user_id, company_id);
CREATE INDEX ix_user_company_roles_role ON user_company_roles (role_id);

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

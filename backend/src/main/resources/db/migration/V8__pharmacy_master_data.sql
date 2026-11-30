-- =====================================================================
-- V8: pharmacy master data (Phase 4)
--   units, tax categories, product categories, manufacturers, products, barcodes,
--   store-level product settings, customers, suppliers.
--
-- The catalogue is shared by all stores of the organization; stores override price,
-- stock levels and availability in store_product_settings. Every row carries tenant_id
-- and organization_id; composite foreign keys keep references inside one organization.
-- =====================================================================

CREATE TABLE units (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    code            VARCHAR(20)  NOT NULL CHECK (code ~ '^[A-Z0-9_]{1,20}$'),
    name            VARCHAR(100) NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_units_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_units_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_units_id_org UNIQUE (id, organization_id)
);

-- GST tax categories. CGST/SGST (intra-state) are half of gst_rate each, IGST equals gst_rate.
CREATE TABLE tax_categories (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID          NOT NULL,
    organization_id UUID          NOT NULL,
    code            VARCHAR(20)   NOT NULL CHECK (code ~ '^[A-Z0-9_]{1,20}$'),
    name            VARCHAR(100)  NOT NULL,
    tax_type        VARCHAR(20)   NOT NULL CHECK (tax_type IN ('TAXABLE', 'NIL_RATED', 'EXEMPT', 'NON_GST')),
    gst_rate        NUMERIC(5, 2) NOT NULL DEFAULT 0 CHECK (gst_rate BETWEEN 0 AND 100),
    cess_rate       NUMERIC(5, 2) NOT NULL DEFAULT 0 CHECK (cess_rate BETWEEN 0 AND 100),
    status          VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_tax_categories_rate CHECK (tax_type = 'TAXABLE' OR (gst_rate = 0 AND cess_rate = 0)),
    CONSTRAINT fk_tax_categories_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_tax_categories_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_tax_categories_id_org UNIQUE (id, organization_id)
);

CREATE TABLE product_categories (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    parent_id       UUID,
    name            VARCHAR(100) NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_product_categories_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_product_categories_id_org UNIQUE (id, organization_id),
    CONSTRAINT fk_product_categories_parent FOREIGN KEY (parent_id, organization_id)
        REFERENCES product_categories (id, organization_id),
    CONSTRAINT ck_product_categories_not_self CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE UNIQUE INDEX uq_product_categories_name ON product_categories
    (organization_id, coalesce(parent_id, '00000000-0000-0000-0000-000000000000'::uuid), lower(name));

CREATE TABLE manufacturers (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    name            VARCHAR(200) NOT NULL,
    short_name      VARCHAR(50),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_manufacturers_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_manufacturers_id_org UNIQUE (id, organization_id)
);
CREATE UNIQUE INDEX uq_manufacturers_name ON manufacturers (organization_id, lower(name));

-- Product master. Prices are per pack (e.g. one strip of 10 tablets).
CREATE TABLE products (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id             UUID           NOT NULL,
    organization_id       UUID           NOT NULL,
    code                  VARCHAR(30)    NOT NULL,
    name                  VARCHAR(200)   NOT NULL,
    generic_name          VARCHAR(300),
    composition           VARCHAR(1000),
    manufacturer_id       UUID,
    category_id           UUID,
    product_type          VARCHAR(20)    NOT NULL DEFAULT 'MEDICINE' CHECK (product_type IN (
                              'MEDICINE', 'OTC', 'SURGICAL', 'COSMETIC', 'NUTRITION', 'AYURVEDIC', 'HOMEOPATHIC',
                              'DEVICE', 'GENERAL')),
    dosage_form           VARCHAR(20) CHECK (dosage_form IN (
                              'TABLET', 'CAPSULE', 'SYRUP', 'SUSPENSION', 'INJECTION', 'OINTMENT', 'CREAM', 'GEL',
                              'DROPS', 'INHALER', 'POWDER', 'SOLUTION', 'SPRAY', 'LOTION', 'SUPPOSITORY', 'PATCH',
                              'OTHER')),
    strength              VARCHAR(100),
    pack_unit_id          UUID           NOT NULL,
    base_unit_id          UUID           NOT NULL,
    units_per_pack        INTEGER        NOT NULL DEFAULT 1 CHECK (units_per_pack BETWEEN 1 AND 100000),
    allow_loose_sale      BOOLEAN        NOT NULL DEFAULT FALSE,
    hsn_code              VARCHAR(8)     NOT NULL CHECK (hsn_code ~ '^[0-9]{4}([0-9]{2}){0,2}$'),
    tax_category_id       UUID           NOT NULL,
    mrp                   NUMERIC(18, 2) NOT NULL CHECK (mrp >= 0),
    purchase_price        NUMERIC(18, 2) CHECK (purchase_price >= 0),
    selling_price         NUMERIC(18, 2) NOT NULL CHECK (selling_price >= 0),
    ptr                   NUMERIC(18, 2) CHECK (ptr >= 0),
    pts                   NUMERIC(18, 2) CHECK (pts >= 0),
    schedule              VARCHAR(10)    NOT NULL DEFAULT 'NONE' CHECK (schedule IN ('NONE', 'G', 'H', 'H1', 'X', 'NARCOTIC')),
    prescription_required BOOLEAN        NOT NULL DEFAULT FALSE,
    status                VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by            UUID,
    updated_by            UUID,
    version               BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_products_selling_le_mrp CHECK (selling_price <= mrp),
    CONSTRAINT ck_products_prescription CHECK (schedule NOT IN ('H', 'H1', 'X', 'NARCOTIC') OR prescription_required),
    CONSTRAINT fk_products_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_products_manufacturer FOREIGN KEY (manufacturer_id, organization_id) REFERENCES manufacturers (id, organization_id),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id, organization_id) REFERENCES product_categories (id, organization_id),
    CONSTRAINT fk_products_pack_unit FOREIGN KEY (pack_unit_id, organization_id) REFERENCES units (id, organization_id),
    CONSTRAINT fk_products_base_unit FOREIGN KEY (base_unit_id, organization_id) REFERENCES units (id, organization_id),
    CONSTRAINT fk_products_tax_category FOREIGN KEY (tax_category_id, organization_id) REFERENCES tax_categories (id, organization_id),
    CONSTRAINT uq_products_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_products_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_products_org_name ON products (organization_id, lower(name));
CREATE INDEX ix_products_org_generic ON products (organization_id, lower(generic_name));
CREATE INDEX ix_products_manufacturer ON products (manufacturer_id);
CREATE INDEX ix_products_category ON products (category_id);

CREATE TABLE product_barcodes (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID        NOT NULL,
    organization_id UUID        NOT NULL,
    product_id      UUID        NOT NULL,
    barcode         VARCHAR(64) NOT NULL CHECK (barcode ~ '^[A-Za-z0-9-]{4,64}$'),
    barcode_type    VARCHAR(20) NOT NULL CHECK (barcode_type IN ('EAN13', 'EAN8', 'UPC', 'INTERNAL', 'OTHER')),
    is_primary      BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      UUID,
    CONSTRAINT fk_product_barcodes_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT uq_product_barcodes_org_barcode UNIQUE (organization_id, barcode)
);
CREATE INDEX ix_product_barcodes_product ON product_barcodes (product_id);
CREATE UNIQUE INDEX uq_product_barcodes_primary ON product_barcodes (product_id) WHERE is_primary;

-- Store-level overrides of the shared catalogue. NULL means "use the catalogue value".
-- Stock levels are in packs.
CREATE TABLE store_product_settings (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID           NOT NULL,
    organization_id  UUID           NOT NULL,
    store_id         UUID           NOT NULL,
    product_id       UUID           NOT NULL,
    selling_price    NUMERIC(18, 2) CHECK (selling_price >= 0),
    min_stock        NUMERIC(18, 3) CHECK (min_stock >= 0),
    reorder_level    NUMERIC(18, 3) CHECK (reorder_level >= 0),
    reorder_quantity NUMERIC(18, 3) CHECK (reorder_quantity > 0),
    is_active        BOOLEAN        NOT NULL DEFAULT TRUE,
    shelf_location   VARCHAR(50),
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by       UUID,
    updated_by       UUID,
    version          BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_store_product_settings_store FOREIGN KEY (store_id, tenant_id) REFERENCES stores (id, tenant_id),
    CONSTRAINT fk_store_product_settings_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT uq_store_product_settings UNIQUE (store_id, product_id)
);
CREATE INDEX ix_store_product_settings_product ON store_product_settings (product_id);

CREATE TABLE customers (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    code            VARCHAR(30)    NOT NULL,
    name            VARCHAR(200)   NOT NULL,
    customer_type   VARCHAR(20)    NOT NULL DEFAULT 'RETAIL' CHECK (customer_type IN ('RETAIL', 'BUSINESS', 'INSTITUTION')),
    mobile          VARCHAR(10) CHECK (mobile IS NULL OR mobile ~ '^[6-9][0-9]{9}$'),
    email           VARCHAR(254),
    gstin           VARCHAR(15) CHECK (gstin IS NULL OR gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$'),
    drug_license_no VARCHAR(100),
    address_line1   VARCHAR(200),
    address_line2   VARCHAR(200),
    city            VARCHAR(100),
    state_code      VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode         VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    credit_limit    NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (credit_limit >= 0),
    credit_days     INTEGER        NOT NULL DEFAULT 0 CHECK (credit_days BETWEEN 0 AND 365),
    opening_balance NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (opening_balance >= 0),
    status          VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_customers_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_customers_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_customers_id_org UNIQUE (id, organization_id)
);
CREATE UNIQUE INDEX uq_customers_mobile ON customers (organization_id, mobile) WHERE mobile IS NOT NULL;
CREATE UNIQUE INDEX uq_customers_gstin ON customers (organization_id, gstin) WHERE gstin IS NOT NULL;
CREATE INDEX ix_customers_org_name ON customers (organization_id, lower(name));

CREATE TABLE suppliers (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    code            VARCHAR(30)    NOT NULL,
    name            VARCHAR(200)   NOT NULL,
    contact_person  VARCHAR(150),
    mobile          VARCHAR(10) CHECK (mobile IS NULL OR mobile ~ '^[6-9][0-9]{9}$'),
    phone           VARCHAR(20),
    email           VARCHAR(254),
    gstin           VARCHAR(15) CHECK (gstin IS NULL OR gstin ~ '^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$'),
    pan             VARCHAR(10) CHECK (pan IS NULL OR pan ~ '^[A-Z]{5}[0-9]{4}[A-Z]$'),
    drug_license_no VARCHAR(100),
    address_line1   VARCHAR(200),
    address_line2   VARCHAR(200),
    city            VARCHAR(100),
    state_code      VARCHAR(2) CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$'),
    pincode         VARCHAR(6) CHECK (pincode IS NULL OR pincode ~ '^[1-9][0-9]{5}$'),
    credit_days     INTEGER        NOT NULL DEFAULT 0 CHECK (credit_days BETWEEN 0 AND 365),
    opening_balance NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (opening_balance >= 0),
    status          VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_suppliers_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT uq_suppliers_org_code UNIQUE (organization_id, code),
    CONSTRAINT uq_suppliers_id_org UNIQUE (id, organization_id)
);
CREATE UNIQUE INDEX uq_suppliers_gstin ON suppliers (organization_id, gstin) WHERE gstin IS NOT NULL;
CREATE INDEX ix_suppliers_org_name ON suppliers (organization_id, lower(name));

-- Default units and GST tax categories of an organization (editable afterwards).
-- Called for every new organization (OrganizationCreatedEvent) and below for existing ones.
-- Tax categories follow the GST slabs in force from 22 September 2025 (0%, 5%, 18%);
-- organizations add other rates themselves.
CREATE FUNCTION provision_pharmacy_master_data(p_tenant UUID, p_org UUID) RETURNS void AS $$
BEGIN
    INSERT INTO units (tenant_id, organization_id, code, name)
    SELECT p_tenant, p_org, v.code, v.name
    FROM (VALUES ('TAB', 'Tablet'), ('CAP', 'Capsule'), ('STRIP', 'Strip'), ('BOX', 'Box'), ('BTL', 'Bottle'),
                 ('VIAL', 'Vial'), ('AMP', 'Ampoule'), ('TUBE', 'Tube'), ('SACHET', 'Sachet'), ('PCS', 'Piece'),
                 ('ML', 'Millilitre'), ('GM', 'Gram'), ('KIT', 'Kit')) AS v (code, name)
    ON CONFLICT (organization_id, code) DO NOTHING;

    INSERT INTO tax_categories (tenant_id, organization_id, code, name, tax_type, gst_rate)
    SELECT p_tenant, p_org, v.code, v.name, v.tax_type, v.rate
    FROM (VALUES ('GST0', 'GST 0% (nil rated)', 'NIL_RATED', 0.00),
                 ('GST5', 'GST 5%', 'TAXABLE', 5.00),
                 ('GST18', 'GST 18%', 'TAXABLE', 18.00),
                 ('EXEMPT', 'Exempt', 'EXEMPT', 0.00)) AS v (code, name, tax_type, rate)
    ON CONFLICT (organization_id, code) DO NOTHING;
END;
$$ LANGUAGE plpgsql;

SELECT provision_pharmacy_master_data(tenant_id, id) FROM organizations;

-- Permissions ---------------------------------------------------------------
INSERT INTO permissions (code, name, module_code, category, description, scope_level, is_read_only) VALUES
    ('PRODUCT_VIEW',         'View products',          'PHARMACY', 'PRODUCT',  'View the product catalogue and its setup',          'STORE',        TRUE),
    ('PRODUCT_MANAGE',       'Manage products',        'PHARMACY', 'PRODUCT',  'Edit products, barcodes, categories, manufacturers, units and tax categories', 'ORGANIZATION', FALSE),
    ('PRODUCT_PRICE_MANAGE', 'Manage store prices',    'PHARMACY', 'PRODUCT',  'Set store selling prices, stock levels and availability', 'STORE',  FALSE),
    ('CUSTOMER_VIEW',        'View customers',         'PHARMACY', 'CUSTOMER', 'View customers',                                    'STORE',        TRUE),
    ('CUSTOMER_MANAGE',      'Manage customers',       'PHARMACY', 'CUSTOMER', 'Add and edit customers',                            'STORE',        FALSE),
    ('SUPPLIER_VIEW',        'View suppliers',         'PHARMACY', 'SUPPLIER', 'View suppliers',                                    'STORE',        TRUE),
    ('SUPPLIER_MANAGE',      'Manage suppliers',       'PHARMACY', 'SUPPLIER', 'Add and edit suppliers',                            'ORGANIZATION', FALSE);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.module_code = 'PHARMACY'
WHERE r.code IN ('OWNER', 'ORG_ADMIN');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('PRODUCT_VIEW', 'CUSTOMER_VIEW', 'SUPPLIER_VIEW')
WHERE r.code = 'ACCOUNTANT';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'PRODUCT_VIEW', 'PRODUCT_PRICE_MANAGE', 'CUSTOMER_VIEW', 'CUSTOMER_MANAGE', 'SUPPLIER_VIEW')
WHERE r.code = 'STORE_MANAGER';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('PRODUCT_VIEW', 'CUSTOMER_VIEW', 'CUSTOMER_MANAGE')
WHERE r.code = 'BILLING_OPERATOR';

-- Configuration ----------------------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('product.code_prefix', 'PHARMACY', 'MASTER_DATA', 'Product code prefix', 'Prefix of automatically numbered product codes', 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"PRD"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 10),
('customer.code_prefix', 'PHARMACY', 'MASTER_DATA', 'Customer code prefix', 'Prefix of automatically numbered customer codes', 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"CUS"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 20),
('supplier.code_prefix', 'PHARMACY', 'MASTER_DATA', 'Supplier code prefix', 'Prefix of automatically numbered supplier codes', 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"SUP"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 30),
('gst.hsn_min_digits', 'PHARMACY', 'GST', 'Minimum HSN digits', 'HSN digits required on products (4 up to Rs 5 crore turnover, 6 above)', 'ENUM',
 '["4","6","8"]', NULL, NULL, NULL, '"4"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 30);

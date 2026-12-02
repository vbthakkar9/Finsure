-- =====================================================================
-- V10: purchase (Phase 6)
--   purchase orders (optional), purchase invoices that post stock and the payable,
--   purchase returns (debit notes) against posted invoices, supplier payments with
--   allocations, and the insert-only supplier ledger.
--
-- Amounts are in rupees (2 decimals); rates are per pack. GST is CGST + SGST when the store's
-- GST state equals the supplier's state (or the supplier has none), IGST otherwise.
-- =====================================================================

CREATE TABLE purchase_orders (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    supplier_id     UUID           NOT NULL,
    po_no           VARCHAR(40)    NOT NULL,
    po_date         DATE           NOT NULL,
    expected_date   DATE,
    status          VARCHAR(20)    NOT NULL DEFAULT 'DRAFT'
                        CHECK (status IN ('DRAFT', 'ORDERED', 'PARTIALLY_RECEIVED', 'RECEIVED', 'CLOSED', 'CANCELLED')),
    remarks         VARCHAR(1000),
    estimated_total NUMERIC(18, 2) NOT NULL DEFAULT 0,
    ordered_at      TIMESTAMPTZ,
    ordered_by      UUID,
    closed_at       TIMESTAMPTZ,
    closed_by       UUID,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID           NOT NULL,
    updated_by      UUID,
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_purchase_orders_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_purchase_orders_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_purchase_orders_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT uq_purchase_orders_number UNIQUE (store_id, po_no),
    CONSTRAINT uq_purchase_orders_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_purchase_orders_store ON purchase_orders (store_id, created_at DESC);
CREATE INDEX ix_purchase_orders_supplier ON purchase_orders (supplier_id);

CREATE TABLE purchase_order_lines (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id          UUID           NOT NULL,
    organization_id   UUID           NOT NULL,
    line_no           INTEGER        NOT NULL CHECK (line_no > 0),
    product_id        UUID           NOT NULL,
    quantity          NUMERIC(18, 3) NOT NULL CHECK (quantity > 0),
    free_quantity     NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (free_quantity >= 0),
    rate              NUMERIC(18, 2) CHECK (rate >= 0),
    received_quantity NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (received_quantity >= 0),
    remarks           VARCHAR(500),
    CONSTRAINT fk_purchase_order_lines_order FOREIGN KEY (order_id, organization_id)
        REFERENCES purchase_orders (id, organization_id) ON DELETE CASCADE,
    CONSTRAINT fk_purchase_order_lines_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT uq_purchase_order_lines_no UNIQUE (order_id, line_no),
    CONSTRAINT uq_purchase_order_lines_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_purchase_order_lines_product ON purchase_order_lines (product_id);

CREATE TABLE purchase_invoices (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id             UUID           NOT NULL,
    organization_id       UUID           NOT NULL,
    store_id              UUID           NOT NULL,
    supplier_id           UUID           NOT NULL,
    purchase_order_id     UUID,
    doc_no                VARCHAR(40)    NOT NULL,
    supplier_invoice_no   VARCHAR(50)    NOT NULL,
    supplier_invoice_date DATE           NOT NULL,
    received_date         DATE           NOT NULL,
    due_date              DATE,
    tax_mode              VARCHAR(10)    NOT NULL CHECK (tax_mode IN ('INTRA', 'INTER')),
    status                VARCHAR(20)    NOT NULL DEFAULT 'DRAFT'
                              CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'POSTED', 'REJECTED', 'CANCELLED')),
    gross_amount          NUMERIC(18, 2) NOT NULL DEFAULT 0,
    discount_amount       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    taxable_amount        NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cgst_amount           NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount           NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount           NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount           NUMERIC(18, 2) NOT NULL DEFAULT 0,
    round_off             NUMERIC(18, 2) NOT NULL DEFAULT 0,
    net_amount            NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (net_amount >= 0),
    supplier_total        NUMERIC(18, 2),
    paid_amount           NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (paid_amount >= 0),
    returned_amount       NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (returned_amount >= 0),
    remarks               VARCHAR(1000),
    submitted_by          UUID,
    submitted_at          TIMESTAMPTZ,
    approved_by           UUID,
    approved_at           TIMESTAMPTZ,
    rejected_by           UUID,
    rejected_at           TIMESTAMPTZ,
    rejection_reason      VARCHAR(500),
    posted_by             UUID,
    posted_at             TIMESTAMPTZ,
    cancelled_by          UUID,
    cancelled_at          TIMESTAMPTZ,
    created_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by            UUID           NOT NULL,
    updated_by            UUID,
    version               BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_purchase_invoices_posted CHECK (status <> 'POSTED' OR posted_at IS NOT NULL),
    CONSTRAINT ck_purchase_invoices_paid CHECK (paid_amount <= net_amount),
    CONSTRAINT fk_purchase_invoices_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_purchase_invoices_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_purchase_invoices_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT fk_purchase_invoices_order FOREIGN KEY (purchase_order_id, organization_id)
        REFERENCES purchase_orders (id, organization_id),
    CONSTRAINT uq_purchase_invoices_number UNIQUE (store_id, doc_no),
    CONSTRAINT uq_purchase_invoices_id_org UNIQUE (id, organization_id)
);
-- A supplier's bill can be entered only once (cancelled and rejected entries don't count).
CREATE UNIQUE INDEX uq_purchase_invoices_supplier_bill ON purchase_invoices
    (organization_id, supplier_id, upper(supplier_invoice_no)) WHERE status NOT IN ('CANCELLED', 'REJECTED');
CREATE INDEX ix_purchase_invoices_store ON purchase_invoices (store_id, created_at DESC);
CREATE INDEX ix_purchase_invoices_supplier ON purchase_invoices (supplier_id, status);

CREATE TABLE purchase_invoice_lines (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_id        UUID           NOT NULL,
    organization_id   UUID           NOT NULL,
    line_no           INTEGER        NOT NULL CHECK (line_no > 0),
    product_id        UUID           NOT NULL,
    po_line_id        UUID,
    batch_no          VARCHAR(30)    NOT NULL CHECK (batch_no ~ '^[A-Za-z0-9/._-]{1,30}$'),
    mfg_date          DATE,
    expiry_date       DATE           NOT NULL,
    mrp               NUMERIC(18, 2) NOT NULL CHECK (mrp > 0),
    selling_price     NUMERIC(18, 2) NOT NULL CHECK (selling_price >= 0),
    quantity          NUMERIC(18, 3) NOT NULL CHECK (quantity > 0),
    free_quantity     NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (free_quantity >= 0),
    rate              NUMERIC(18, 2) NOT NULL CHECK (rate >= 0),
    discount_percent  NUMERIC(5, 2)  NOT NULL DEFAULT 0 CHECK (discount_percent BETWEEN 0 AND 100),
    gross_amount      NUMERIC(18, 2) NOT NULL,
    discount_amount   NUMERIC(18, 2) NOT NULL,
    taxable_amount    NUMERIC(18, 2) NOT NULL,
    hsn_code          VARCHAR(8)     NOT NULL,
    tax_category_id   UUID           NOT NULL,
    gst_rate          NUMERIC(5, 2)  NOT NULL,
    cess_rate         NUMERIC(5, 2)  NOT NULL DEFAULT 0,
    cgst_amount       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    line_total        NUMERIC(18, 2) NOT NULL,
    cost_price        NUMERIC(18, 2) NOT NULL CHECK (cost_price >= 0),
    batch_id          UUID,
    returned_quantity NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (returned_quantity >= 0),
    CONSTRAINT ck_purchase_invoice_lines_selling CHECK (selling_price <= mrp),
    CONSTRAINT ck_purchase_invoice_lines_dates CHECK (mfg_date IS NULL OR mfg_date <= expiry_date),
    CONSTRAINT ck_purchase_invoice_lines_returned CHECK (returned_quantity <= quantity + free_quantity),
    CONSTRAINT fk_purchase_invoice_lines_invoice FOREIGN KEY (invoice_id, organization_id)
        REFERENCES purchase_invoices (id, organization_id) ON DELETE CASCADE,
    CONSTRAINT fk_purchase_invoice_lines_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_purchase_invoice_lines_po_line FOREIGN KEY (po_line_id, organization_id)
        REFERENCES purchase_order_lines (id, organization_id),
    CONSTRAINT fk_purchase_invoice_lines_tax FOREIGN KEY (tax_category_id, organization_id)
        REFERENCES tax_categories (id, organization_id),
    CONSTRAINT fk_purchase_invoice_lines_batch FOREIGN KEY (batch_id, organization_id) REFERENCES stock_batches (id, organization_id),
    CONSTRAINT uq_purchase_invoice_lines_no UNIQUE (invoice_id, line_no),
    CONSTRAINT uq_purchase_invoice_lines_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_purchase_invoice_lines_product ON purchase_invoice_lines (product_id);
CREATE INDEX ix_purchase_invoice_lines_batch ON purchase_invoice_lines (batch_id) WHERE batch_id IS NOT NULL;

-- Debit notes: goods sent back to the supplier against a posted invoice.
CREATE TABLE purchase_returns (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    supplier_id     UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    doc_no          VARCHAR(40)    NOT NULL,
    return_date     DATE           NOT NULL,
    status          VARCHAR(20)    NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'POSTED', 'CANCELLED')),
    reason          VARCHAR(500),
    taxable_amount  NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    round_off       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    net_amount      NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (net_amount >= 0),
    posted_by       UUID,
    posted_at       TIMESTAMPTZ,
    cancelled_by    UUID,
    cancelled_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID           NOT NULL,
    updated_by      UUID,
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_purchase_returns_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_purchase_returns_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_purchase_returns_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT fk_purchase_returns_invoice FOREIGN KEY (invoice_id, organization_id) REFERENCES purchase_invoices (id, organization_id),
    CONSTRAINT uq_purchase_returns_number UNIQUE (store_id, doc_no),
    CONSTRAINT uq_purchase_returns_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_purchase_returns_invoice ON purchase_returns (invoice_id);
CREATE INDEX ix_purchase_returns_store ON purchase_returns (store_id, created_at DESC);

CREATE TABLE purchase_return_lines (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    return_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    line_no         INTEGER        NOT NULL CHECK (line_no > 0),
    invoice_line_id UUID           NOT NULL,
    product_id      UUID           NOT NULL,
    batch_id        UUID           NOT NULL,
    quantity        NUMERIC(18, 3) NOT NULL CHECK (quantity > 0),
    rate            NUMERIC(18, 2) NOT NULL,
    taxable_amount  NUMERIC(18, 2) NOT NULL,
    cgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    line_total      NUMERIC(18, 2) NOT NULL,
    CONSTRAINT fk_purchase_return_lines_return FOREIGN KEY (return_id, organization_id)
        REFERENCES purchase_returns (id, organization_id) ON DELETE CASCADE,
    CONSTRAINT fk_purchase_return_lines_invoice_line FOREIGN KEY (invoice_line_id, organization_id)
        REFERENCES purchase_invoice_lines (id, organization_id),
    CONSTRAINT fk_purchase_return_lines_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_purchase_return_lines_batch FOREIGN KEY (batch_id, organization_id) REFERENCES stock_batches (id, organization_id),
    CONSTRAINT uq_purchase_return_lines_no UNIQUE (return_id, line_no)
);

CREATE TABLE supplier_payments (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    supplier_id     UUID           NOT NULL,
    payment_no      VARCHAR(40)    NOT NULL,
    payment_date    DATE           NOT NULL,
    mode            VARCHAR(20)    NOT NULL CHECK (mode IN ('CASH', 'BANK_TRANSFER', 'UPI', 'CHEQUE', 'CARD')),
    reference       VARCHAR(100),
    amount          NUMERIC(18, 2) NOT NULL CHECK (amount > 0),
    status          VARCHAR(20)    NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED', 'CANCELLED')),
    remarks         VARCHAR(500),
    cancel_reason   VARCHAR(500),
    cancelled_by    UUID,
    cancelled_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID           NOT NULL,
    updated_by      UUID,
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_supplier_payments_reference CHECK (mode IN ('CASH') OR reference IS NOT NULL),
    CONSTRAINT fk_supplier_payments_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_supplier_payments_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_supplier_payments_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT uq_supplier_payments_number UNIQUE (store_id, payment_no),
    CONSTRAINT uq_supplier_payments_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_supplier_payments_supplier ON supplier_payments (supplier_id, payment_date DESC);
CREATE INDEX ix_supplier_payments_store ON supplier_payments (store_id, created_at DESC);

CREATE TABLE supplier_payment_allocations (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id      UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    amount          NUMERIC(18, 2) NOT NULL CHECK (amount > 0),
    CONSTRAINT fk_supplier_payment_allocations_payment FOREIGN KEY (payment_id, organization_id)
        REFERENCES supplier_payments (id, organization_id),
    CONSTRAINT fk_supplier_payment_allocations_invoice FOREIGN KEY (invoice_id, organization_id)
        REFERENCES purchase_invoices (id, organization_id),
    CONSTRAINT uq_supplier_payment_allocations UNIQUE (payment_id, invoice_id)
);
CREATE INDEX ix_supplier_payment_allocations_invoice ON supplier_payment_allocations (invoice_id);

-- The supplier (payable) ledger. Insert-only; credit increases what we owe, debit reduces it.
-- The supplier's opening balance (suppliers.opening_balance) is the starting point.
CREATE TABLE supplier_ledger_entries (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    seq             BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    supplier_id     UUID           NOT NULL,
    entry_date      DATE           NOT NULL,
    entry_type      VARCHAR(30)    NOT NULL CHECK (entry_type IN ('INVOICE', 'RETURN', 'PAYMENT', 'PAYMENT_CANCELLED')),
    debit           NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (debit >= 0),
    credit          NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (credit >= 0),
    reference_type  VARCHAR(30)    NOT NULL,
    reference_id    UUID           NOT NULL,
    reference_no    VARCHAR(60),
    narration       VARCHAR(500),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID,
    CONSTRAINT ck_supplier_ledger_amount CHECK ((debit > 0) <> (credit > 0)),
    CONSTRAINT fk_supplier_ledger_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_supplier_ledger_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_supplier_ledger_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT uq_supplier_ledger_reference UNIQUE (entry_type, reference_id)
);
CREATE INDEX ix_supplier_ledger_supplier ON supplier_ledger_entries (supplier_id, entry_date, seq);

CREATE FUNCTION fn_supplier_ledger_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'supplier_ledger_entries is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_supplier_ledger_immutable
    BEFORE UPDATE OR DELETE ON supplier_ledger_entries
    FOR EACH ROW EXECUTE FUNCTION fn_supplier_ledger_immutable();

-- Permissions ---------------------------------------------------------------
INSERT INTO permissions (code, name, module_code, category, description, scope_level, is_read_only) VALUES
    ('PURCHASE_VIEW',           'View purchases',            'PHARMACY', 'PURCHASE', 'View purchase orders, invoices, returns and payments',  'STORE', TRUE),
    ('PURCHASE_ORDER_MANAGE',   'Manage purchase orders',    'PHARMACY', 'PURCHASE', 'Create, place, close and cancel purchase orders',       'STORE', FALSE),
    ('PURCHASE_INVOICE_MANAGE', 'Enter purchase invoices',   'PHARMACY', 'PURCHASE', 'Enter and submit supplier invoices',                    'STORE', FALSE),
    ('PURCHASE_APPROVE',        'Approve purchase invoices', 'PHARMACY', 'PURCHASE', 'Approve or reject purchase invoices',                   'STORE', FALSE),
    ('PURCHASE_RETURN_MANAGE',  'Manage purchase returns',   'PHARMACY', 'PURCHASE', 'Return goods to suppliers (debit notes)',               'STORE', FALSE),
    ('SUPPLIER_PAYMENT_MANAGE', 'Record supplier payments',  'PHARMACY', 'PURCHASE', 'Record and cancel payments to suppliers',               'STORE', FALSE),
    ('SUPPLIER_LEDGER_VIEW',    'View supplier ledger',      'PHARMACY', 'PURCHASE', 'View supplier ledgers and outstanding balances',        'STORE', TRUE);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.category = 'PURCHASE' AND p.module_code = 'PHARMACY'
WHERE r.code IN ('OWNER', 'ORG_ADMIN', 'STORE_MANAGER');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('PURCHASE_VIEW', 'SUPPLIER_PAYMENT_MANAGE', 'SUPPLIER_LEDGER_VIEW')
WHERE r.code = 'ACCOUNTANT';

-- Configuration ----------------------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('purchase.allow_self_approval', 'PHARMACY', 'PURCHASE', 'Allow self-approval', 'Whether the person who entered a purchase invoice may approve it', 'BOOLEAN',
 NULL, NULL, NULL, NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 50),
('purchase.order_prefix', 'PHARMACY', 'PURCHASE', 'Purchase order number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"PO"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 60),
('purchase.invoice_prefix', 'PHARMACY', 'PURCHASE', 'Purchase invoice number prefix', 'Our own number for entered supplier invoices', 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"PUR"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 70),
('purchase.return_prefix', 'PHARMACY', 'PURCHASE', 'Purchase return number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"PRT"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 80),
('purchase.payment_prefix', 'PHARMACY', 'PURCHASE', 'Supplier payment number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"PAY"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 90);

-- =====================================================================
-- V11: sales and billing (Phase 7)
--   sales invoices posted at the counter (with tenders and batch-wise lines), sales returns
--   (credit notes), customer receipts with allocations, and the insert-only customer ledger.
--
-- Prices are per pack. In TAX_INCLUSIVE mode (default) the line amount includes GST and the
-- taxable value is extracted from it. Whole packs only in this phase.
-- =====================================================================

CREATE TABLE sales_invoices (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id              UUID           NOT NULL,
    organization_id        UUID           NOT NULL,
    store_id               UUID           NOT NULL,
    invoice_no             VARCHAR(40)    NOT NULL,
    invoice_date           DATE           NOT NULL,
    client_request_id      UUID           NOT NULL,
    customer_id            UUID,
    customer_name          VARCHAR(200),
    customer_mobile        VARCHAR(10) CHECK (customer_mobile IS NULL OR customer_mobile ~ '^[6-9][0-9]{9}$'),
    customer_gstin         VARCHAR(15),
    place_of_supply        VARCHAR(2),
    tax_mode               VARCHAR(10)    NOT NULL CHECK (tax_mode IN ('INTRA', 'INTER')),
    pricing_mode           VARCHAR(20)    NOT NULL CHECK (pricing_mode IN ('TAX_INCLUSIVE', 'TAX_EXCLUSIVE')),
    prescription_confirmed BOOLEAN        NOT NULL DEFAULT FALSE,
    gross_amount           NUMERIC(18, 2) NOT NULL,
    discount_amount        NUMERIC(18, 2) NOT NULL,
    taxable_amount         NUMERIC(18, 2) NOT NULL,
    cgst_amount            NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount            NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount            NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount            NUMERIC(18, 2) NOT NULL DEFAULT 0,
    round_off              NUMERIC(18, 2) NOT NULL DEFAULT 0,
    net_amount             NUMERIC(18, 2) NOT NULL CHECK (net_amount >= 0),
    paid_amount            NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (paid_amount >= 0),
    credit_amount          NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (credit_amount >= 0),
    received_amount        NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (received_amount >= 0),
    credited_amount        NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (credited_amount >= 0),
    returned_amount        NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (returned_amount >= 0),
    status                 VARCHAR(20)    NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED')),
    remarks                VARCHAR(500),
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by             UUID           NOT NULL,
    version                BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_sales_invoices_tenders CHECK (paid_amount + credit_amount = net_amount),
    CONSTRAINT ck_sales_invoices_credit CHECK (received_amount + credited_amount <= credit_amount),
    CONSTRAINT ck_sales_invoices_credit_customer CHECK (credit_amount = 0 OR customer_id IS NOT NULL),
    CONSTRAINT fk_sales_invoices_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_sales_invoices_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_sales_invoices_customer FOREIGN KEY (customer_id, organization_id) REFERENCES customers (id, organization_id),
    CONSTRAINT uq_sales_invoices_number UNIQUE (store_id, invoice_no),
    CONSTRAINT uq_sales_invoices_request UNIQUE (store_id, client_request_id),
    CONSTRAINT uq_sales_invoices_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_sales_invoices_store_date ON sales_invoices (store_id, invoice_date DESC, created_at DESC);
CREATE INDEX ix_sales_invoices_customer ON sales_invoices (customer_id) WHERE customer_id IS NOT NULL;

CREATE TABLE sales_invoice_lines (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_id        UUID           NOT NULL,
    organization_id   UUID           NOT NULL,
    line_no           INTEGER        NOT NULL CHECK (line_no > 0),
    product_id        UUID           NOT NULL,
    batch_id          UUID           NOT NULL,
    quantity          NUMERIC(18, 3) NOT NULL CHECK (quantity > 0),
    mrp               NUMERIC(18, 2) NOT NULL,
    unit_price        NUMERIC(18, 2) NOT NULL CHECK (unit_price >= 0),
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
    cost_price        NUMERIC(18, 2) NOT NULL,
    schedule          VARCHAR(10)    NOT NULL,
    manual_batch      BOOLEAN        NOT NULL DEFAULT FALSE,
    returned_quantity NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (returned_quantity >= 0),
    CONSTRAINT ck_sales_invoice_lines_returned CHECK (returned_quantity <= quantity),
    CONSTRAINT ck_sales_invoice_lines_price CHECK (unit_price <= mrp),
    CONSTRAINT fk_sales_invoice_lines_invoice FOREIGN KEY (invoice_id, organization_id)
        REFERENCES sales_invoices (id, organization_id),
    CONSTRAINT fk_sales_invoice_lines_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_sales_invoice_lines_batch FOREIGN KEY (batch_id, organization_id) REFERENCES stock_batches (id, organization_id),
    CONSTRAINT fk_sales_invoice_lines_tax FOREIGN KEY (tax_category_id, organization_id) REFERENCES tax_categories (id, organization_id),
    CONSTRAINT uq_sales_invoice_lines_no UNIQUE (invoice_id, line_no),
    CONSTRAINT uq_sales_invoice_lines_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_sales_invoice_lines_product ON sales_invoice_lines (product_id);
CREATE INDEX ix_sales_invoice_lines_batch ON sales_invoice_lines (batch_id);

CREATE TABLE sales_invoice_payments (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    invoice_id      UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    mode            VARCHAR(20)    NOT NULL CHECK (mode IN ('CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'CREDIT')),
    amount          NUMERIC(18, 2) NOT NULL CHECK (amount > 0),
    reference       VARCHAR(100),
    CONSTRAINT fk_sales_invoice_payments_invoice FOREIGN KEY (invoice_id, organization_id)
        REFERENCES sales_invoices (id, organization_id)
);
CREATE INDEX ix_sales_invoice_payments_invoice ON sales_invoice_payments (invoice_id);

-- Credit notes: goods taken back against an invoice, posted at once.
CREATE TABLE sales_returns (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    customer_id     UUID,
    credit_note_no  VARCHAR(40)    NOT NULL,
    return_date     DATE           NOT NULL,
    refund_mode     VARCHAR(20)    NOT NULL CHECK (refund_mode IN ('CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'CREDIT_NOTE')),
    refund_reference VARCHAR(100),
    reason          VARCHAR(500),
    taxable_amount  NUMERIC(18, 2) NOT NULL,
    cgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    round_off       NUMERIC(18, 2) NOT NULL DEFAULT 0,
    net_amount      NUMERIC(18, 2) NOT NULL CHECK (net_amount >= 0),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID           NOT NULL,
    CONSTRAINT ck_sales_returns_credit_note CHECK (refund_mode <> 'CREDIT_NOTE' OR customer_id IS NOT NULL),
    CONSTRAINT fk_sales_returns_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_sales_returns_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_sales_returns_invoice FOREIGN KEY (invoice_id, organization_id) REFERENCES sales_invoices (id, organization_id),
    CONSTRAINT fk_sales_returns_customer FOREIGN KEY (customer_id, organization_id) REFERENCES customers (id, organization_id),
    CONSTRAINT uq_sales_returns_number UNIQUE (store_id, credit_note_no),
    CONSTRAINT uq_sales_returns_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_sales_returns_invoice ON sales_returns (invoice_id);
CREATE INDEX ix_sales_returns_store ON sales_returns (store_id, created_at DESC);

CREATE TABLE sales_return_lines (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    return_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    line_no         INTEGER        NOT NULL CHECK (line_no > 0),
    invoice_line_id UUID           NOT NULL,
    product_id      UUID           NOT NULL,
    batch_id        UUID           NOT NULL,
    quantity        NUMERIC(18, 3) NOT NULL CHECK (quantity > 0),
    taxable_amount  NUMERIC(18, 2) NOT NULL,
    cgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    sgst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    igst_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    cess_amount     NUMERIC(18, 2) NOT NULL DEFAULT 0,
    line_total      NUMERIC(18, 2) NOT NULL,
    CONSTRAINT fk_sales_return_lines_return FOREIGN KEY (return_id, organization_id)
        REFERENCES sales_returns (id, organization_id),
    CONSTRAINT fk_sales_return_lines_invoice_line FOREIGN KEY (invoice_line_id, organization_id)
        REFERENCES sales_invoice_lines (id, organization_id),
    CONSTRAINT fk_sales_return_lines_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_sales_return_lines_batch FOREIGN KEY (batch_id, organization_id) REFERENCES stock_batches (id, organization_id),
    CONSTRAINT uq_sales_return_lines_no UNIQUE (return_id, line_no)
);

CREATE TABLE customer_receipts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    customer_id     UUID           NOT NULL,
    receipt_no      VARCHAR(40)    NOT NULL,
    receipt_date    DATE           NOT NULL,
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
    CONSTRAINT ck_customer_receipts_reference CHECK (mode = 'CASH' OR reference IS NOT NULL),
    CONSTRAINT fk_customer_receipts_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_customer_receipts_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_customer_receipts_customer FOREIGN KEY (customer_id, organization_id) REFERENCES customers (id, organization_id),
    CONSTRAINT uq_customer_receipts_number UNIQUE (store_id, receipt_no),
    CONSTRAINT uq_customer_receipts_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_customer_receipts_customer ON customer_receipts (customer_id, receipt_date DESC);
CREATE INDEX ix_customer_receipts_store ON customer_receipts (store_id, created_at DESC);

CREATE TABLE customer_receipt_allocations (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    receipt_id      UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    amount          NUMERIC(18, 2) NOT NULL CHECK (amount > 0),
    CONSTRAINT fk_customer_receipt_allocations_receipt FOREIGN KEY (receipt_id, organization_id)
        REFERENCES customer_receipts (id, organization_id),
    CONSTRAINT fk_customer_receipt_allocations_invoice FOREIGN KEY (invoice_id, organization_id)
        REFERENCES sales_invoices (id, organization_id),
    CONSTRAINT uq_customer_receipt_allocations UNIQUE (receipt_id, invoice_id)
);
CREATE INDEX ix_customer_receipt_allocations_invoice ON customer_receipt_allocations (invoice_id);

-- The customer (receivable) ledger. Insert-only; debit increases what the customer owes.
-- The customer's opening balance (customers.opening_balance) is the starting point.
CREATE TABLE customer_ledger_entries (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    seq             BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    tenant_id       UUID           NOT NULL,
    organization_id UUID           NOT NULL,
    store_id        UUID           NOT NULL,
    customer_id     UUID           NOT NULL,
    entry_date      DATE           NOT NULL,
    entry_type      VARCHAR(30)    NOT NULL CHECK (entry_type IN ('INVOICE', 'CREDIT_NOTE', 'RECEIPT', 'RECEIPT_CANCELLED')),
    debit           NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (debit >= 0),
    credit          NUMERIC(18, 2) NOT NULL DEFAULT 0 CHECK (credit >= 0),
    reference_type  VARCHAR(30)    NOT NULL,
    reference_id    UUID           NOT NULL,
    reference_no    VARCHAR(60),
    narration       VARCHAR(500),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by      UUID,
    CONSTRAINT ck_customer_ledger_amount CHECK ((debit > 0) <> (credit > 0)),
    CONSTRAINT fk_customer_ledger_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_customer_ledger_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_customer_ledger_customer FOREIGN KEY (customer_id, organization_id) REFERENCES customers (id, organization_id),
    CONSTRAINT uq_customer_ledger_reference UNIQUE (entry_type, reference_id)
);
CREATE INDEX ix_customer_ledger_customer ON customer_ledger_entries (customer_id, entry_date, seq);

CREATE FUNCTION fn_customer_ledger_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'customer_ledger_entries is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_customer_ledger_immutable
    BEFORE UPDATE OR DELETE ON customer_ledger_entries
    FOR EACH ROW EXECUTE FUNCTION fn_customer_ledger_immutable();

-- Permissions ---------------------------------------------------------------
INSERT INTO permissions (code, name, module_code, category, description, scope_level, is_read_only) VALUES
    ('SALES_VIEW',              'View sales',                 'PHARMACY', 'SALES', 'View sales invoices, returns and receipts',           'STORE', TRUE),
    ('SALES_CREATE',            'Bill customers',             'PHARMACY', 'SALES', 'Create sales invoices at the counter',                'STORE', FALSE),
    ('SALES_DISCOUNT_OVERRIDE', 'Give higher discounts',      'PHARMACY', 'SALES', 'Give discounts above the configured maximum',         'STORE', FALSE),
    ('SALES_BATCH_OVERRIDE',    'Choose batches manually',    'PHARMACY', 'SALES', 'Sell a batch other than the first to expire (FEFO)',  'STORE', FALSE),
    ('SALES_CREDIT',            'Sell on credit',             'PHARMACY', 'SALES', 'Use the credit tender for customers',                 'STORE', FALSE),
    ('SALES_RETURN',            'Take sales returns',         'PHARMACY', 'SALES', 'Take goods back and issue credit notes or refunds',   'STORE', FALSE),
    ('CUSTOMER_RECEIPT_MANAGE', 'Receive customer payments',  'PHARMACY', 'SALES', 'Record and cancel payments received from customers',  'STORE', FALSE),
    ('CUSTOMER_LEDGER_VIEW',    'View customer ledger',       'PHARMACY', 'SALES', 'View customer ledgers and outstanding balances',      'STORE', TRUE);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.category = 'SALES' AND p.module_code = 'PHARMACY'
WHERE r.code IN ('OWNER', 'ORG_ADMIN', 'STORE_MANAGER');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN (
    'SALES_VIEW', 'SALES_CREATE', 'SALES_CREDIT', 'CUSTOMER_RECEIPT_MANAGE', 'CUSTOMER_LEDGER_VIEW')
WHERE r.code = 'BILLING_OPERATOR';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('SALES_VIEW', 'CUSTOMER_LEDGER_VIEW', 'CUSTOMER_RECEIPT_MANAGE')
WHERE r.code = 'ACCOUNTANT';

-- Configuration ----------------------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('billing.return_window_days', 'PHARMACY', 'BILLING', 'Sales return window (days)', 'Goods can be taken back within this many days of the sale', 'INTEGER',
 NULL, 0, 365, NULL, '30', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 100),
('billing.credit_note_prefix', 'PHARMACY', 'BILLING', 'Credit note prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"CN"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 110),
('billing.receipt_prefix', 'PHARMACY', 'BILLING', 'Customer receipt prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"RCT"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 120);

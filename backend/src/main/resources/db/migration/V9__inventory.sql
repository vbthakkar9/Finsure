-- =====================================================================
-- V9: inventory (Phase 5)
--   batches, stock balances, the insert-only stock ledger and inventory documents
--   (opening stock, adjustments, write-offs, stock counts and store transfers).
--
-- The store is the stock location (no warehouses). Quantities are in packs, costs per pack.
-- Balances and batches change only together with a stock_movements row, written by
-- StockLedgerService in the same transaction.
-- =====================================================================

ALTER TABLE stores ADD CONSTRAINT uq_stores_id_org UNIQUE (id, organization_id);

CREATE TABLE stock_batches (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id          UUID           NOT NULL,
    organization_id    UUID           NOT NULL,
    store_id           UUID           NOT NULL,
    product_id         UUID           NOT NULL,
    batch_no           VARCHAR(30)    NOT NULL CHECK (batch_no ~ '^[A-Za-z0-9/._-]{1,30}$'),
    mfg_date           DATE,
    expiry_date        DATE           NOT NULL,
    mrp                NUMERIC(18, 2) NOT NULL CHECK (mrp >= 0),
    cost_price         NUMERIC(18, 2) NOT NULL CHECK (cost_price >= 0),
    selling_price      NUMERIC(18, 2) NOT NULL CHECK (selling_price >= 0),
    supplier_id        UUID,
    quantity_received  NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (quantity_received >= 0),
    quantity_available NUMERIC(18, 3) NOT NULL DEFAULT 0 CHECK (quantity_available >= 0),
    source_type        VARCHAR(30)    NOT NULL,
    source_document_id UUID,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by         UUID,
    updated_by         UUID,
    version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_stock_batches_selling_le_mrp CHECK (selling_price <= mrp),
    CONSTRAINT ck_stock_batches_dates CHECK (mfg_date IS NULL OR mfg_date <= expiry_date),
    CONSTRAINT fk_stock_batches_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_stock_batches_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_stock_batches_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_stock_batches_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT uq_stock_batches_id_org UNIQUE (id, organization_id)
);
CREATE UNIQUE INDEX uq_stock_batches_number ON stock_batches (store_id, product_id, upper(batch_no));
CREATE INDEX ix_stock_batches_product ON stock_batches (product_id, store_id);
CREATE INDEX ix_stock_batches_expiry ON stock_batches (store_id, expiry_date) WHERE quantity_available > 0;
CREATE INDEX ix_stock_batches_supplier ON stock_batches (supplier_id) WHERE supplier_id IS NOT NULL;

-- One row per store and product; quantity is the sum of its batches, avg_cost the moving
-- weighted-average cost per pack.
CREATE TABLE stock_balances (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID           NOT NULL,
    organization_id  UUID           NOT NULL,
    store_id         UUID           NOT NULL,
    product_id       UUID           NOT NULL,
    quantity         NUMERIC(18, 3) NOT NULL DEFAULT 0,
    avg_cost         NUMERIC(18, 4) NOT NULL DEFAULT 0 CHECK (avg_cost >= 0),
    last_movement_at TIMESTAMPTZ,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    version          BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_stock_balances_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_stock_balances_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_stock_balances_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT uq_stock_balances UNIQUE (store_id, product_id)
);
CREATE INDEX ix_stock_balances_product ON stock_balances (product_id);

CREATE TABLE inventory_documents (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID          NOT NULL,
    organization_id  UUID          NOT NULL,
    store_id         UUID          NOT NULL,
    target_store_id  UUID,
    doc_type         VARCHAR(20)   NOT NULL CHECK (doc_type IN ('OPENING', 'ADJUSTMENT', 'WRITE_OFF', 'COUNT', 'TRANSFER')),
    doc_no           VARCHAR(40)   NOT NULL,
    doc_date         DATE          NOT NULL,
    status           VARCHAR(20)   NOT NULL DEFAULT 'DRAFT'
                         CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'POSTED', 'REJECTED', 'CANCELLED')),
    reason           VARCHAR(500),
    remarks          VARCHAR(1000),
    count_category_id UUID,
    submitted_by     UUID,
    submitted_at     TIMESTAMPTZ,
    approved_by      UUID,
    approved_at      TIMESTAMPTZ,
    rejected_by      UUID,
    rejected_at      TIMESTAMPTZ,
    rejection_reason VARCHAR(500),
    posted_by        UUID,
    posted_at        TIMESTAMPTZ,
    cancelled_by     UUID,
    cancelled_at     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by       UUID          NOT NULL,
    updated_by       UUID,
    version          BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_inventory_documents_target CHECK (
        (doc_type = 'TRANSFER' AND target_store_id IS NOT NULL AND target_store_id <> store_id)
        OR (doc_type <> 'TRANSFER' AND target_store_id IS NULL)),
    CONSTRAINT ck_inventory_documents_posted CHECK (status <> 'POSTED' OR posted_at IS NOT NULL),
    CONSTRAINT fk_inventory_documents_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_inventory_documents_target FOREIGN KEY (target_store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_inventory_documents_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_inventory_documents_category FOREIGN KEY (count_category_id, organization_id)
        REFERENCES product_categories (id, organization_id),
    CONSTRAINT uq_inventory_documents_number UNIQUE (store_id, doc_type, doc_no),
    CONSTRAINT uq_inventory_documents_id_org UNIQUE (id, organization_id)
);
CREATE INDEX ix_inventory_documents_store ON inventory_documents (store_id, created_at DESC);
CREATE INDEX ix_inventory_documents_target ON inventory_documents (target_store_id) WHERE target_store_id IS NOT NULL;
CREATE INDEX ix_inventory_documents_pending ON inventory_documents (organization_id, status) WHERE status = 'PENDING_APPROVAL';

-- Lines. batch_id NULL means a new batch described by the batch_* columns (opening stock).
-- quantity: OPENING/WRITE_OFF/TRANSFER > 0; ADJUSTMENT signed; COUNT unused (counted_quantity).
CREATE TABLE inventory_document_lines (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id      UUID           NOT NULL,
    organization_id  UUID           NOT NULL,
    line_no          INTEGER        NOT NULL CHECK (line_no > 0),
    product_id       UUID           NOT NULL,
    batch_id         UUID,
    batch_no         VARCHAR(30) CHECK (batch_no IS NULL OR batch_no ~ '^[A-Za-z0-9/._-]{1,30}$'),
    mfg_date         DATE,
    expiry_date      DATE,
    mrp              NUMERIC(18, 2) CHECK (mrp >= 0),
    cost_price       NUMERIC(18, 2) CHECK (cost_price >= 0),
    selling_price    NUMERIC(18, 2) CHECK (selling_price >= 0),
    supplier_id      UUID,
    quantity         NUMERIC(18, 3),
    system_quantity  NUMERIC(18, 3) CHECK (system_quantity >= 0),
    counted_quantity NUMERIC(18, 3) CHECK (counted_quantity >= 0),
    reason_code      VARCHAR(20) CHECK (reason_code IN ('DAMAGED', 'EXPIRED', 'LOST', 'FOUND', 'CORRECTION', 'OTHER')),
    remarks          VARCHAR(500),
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ck_inventory_document_lines_batch CHECK (batch_id IS NOT NULL OR (batch_no IS NOT NULL AND expiry_date IS NOT NULL
        AND mrp IS NOT NULL AND cost_price IS NOT NULL AND selling_price IS NOT NULL)),
    CONSTRAINT fk_inventory_document_lines_document FOREIGN KEY (document_id, organization_id)
        REFERENCES inventory_documents (id, organization_id) ON DELETE CASCADE,
    CONSTRAINT fk_inventory_document_lines_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_inventory_document_lines_batch FOREIGN KEY (batch_id, organization_id) REFERENCES stock_batches (id, organization_id),
    CONSTRAINT fk_inventory_document_lines_supplier FOREIGN KEY (supplier_id, organization_id) REFERENCES suppliers (id, organization_id),
    CONSTRAINT uq_inventory_document_lines_no UNIQUE (document_id, line_no)
);
CREATE INDEX ix_inventory_document_lines_product ON inventory_document_lines (product_id);
CREATE INDEX ix_inventory_document_lines_batch ON inventory_document_lines (batch_id) WHERE batch_id IS NOT NULL;

-- The stock ledger. Insert-only: corrections are new movements, never edits.
CREATE TABLE stock_movements (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    seq                   BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
    tenant_id             UUID           NOT NULL,
    organization_id       UUID           NOT NULL,
    store_id              UUID           NOT NULL,
    product_id            UUID           NOT NULL,
    batch_id              UUID           NOT NULL,
    movement_type         VARCHAR(30)    NOT NULL CHECK (movement_type IN (
                              'OPENING', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT', 'DAMAGE_WRITE_OFF', 'EXPIRY_WRITE_OFF',
                              'COUNT_GAIN', 'COUNT_LOSS', 'TRANSFER_OUT', 'TRANSFER_IN',
                              'PURCHASE', 'PURCHASE_RETURN', 'SALE', 'SALE_RETURN')),
    quantity              NUMERIC(18, 3) NOT NULL CHECK (quantity <> 0),
    unit_cost             NUMERIC(18, 2) NOT NULL CHECK (unit_cost >= 0),
    value                 NUMERIC(18, 2) NOT NULL,
    batch_balance_after   NUMERIC(18, 3) NOT NULL,
    product_balance_after NUMERIC(18, 3) NOT NULL,
    reference_type        VARCHAR(30)    NOT NULL,
    reference_id          UUID           NOT NULL,
    reference_line_id     UUID           NOT NULL,
    reference_no          VARCHAR(40),
    reason                VARCHAR(500),
    occurred_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    created_by            UUID,
    CONSTRAINT fk_stock_movements_store FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    CONSTRAINT fk_stock_movements_org_tenant FOREIGN KEY (organization_id, tenant_id) REFERENCES organizations (id, tenant_id),
    CONSTRAINT fk_stock_movements_product FOREIGN KEY (product_id, organization_id) REFERENCES products (id, organization_id),
    CONSTRAINT fk_stock_movements_batch FOREIGN KEY (batch_id, organization_id) REFERENCES stock_batches (id, organization_id),
    -- One movement per document line and batch: a line can't be posted twice.
    CONSTRAINT uq_stock_movements_reference UNIQUE (reference_type, reference_line_id, batch_id)
);
CREATE INDEX ix_stock_movements_store_product ON stock_movements (store_id, product_id, seq);
CREATE INDEX ix_stock_movements_batch ON stock_movements (batch_id, seq);
CREATE INDEX ix_stock_movements_org_time ON stock_movements (organization_id, occurred_at DESC);
CREATE INDEX ix_stock_movements_reference ON stock_movements (reference_id);

CREATE FUNCTION fn_stock_movements_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'stock_movements is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_stock_movements_immutable
    BEFORE UPDATE OR DELETE ON stock_movements
    FOR EACH ROW EXECUTE FUNCTION fn_stock_movements_immutable();

-- Permissions ---------------------------------------------------------------
INSERT INTO permissions (code, name, module_code, category, description, scope_level, is_read_only) VALUES
    ('INVENTORY_VIEW',           'View stock',              'PHARMACY', 'INVENTORY', 'View stock, batches, the stock ledger, expiry and reorder reports', 'STORE', TRUE),
    ('INVENTORY_VALUATION_VIEW', 'View stock valuation',    'PHARMACY', 'INVENTORY', 'View stock costs and valuation',                                    'STORE', TRUE),
    ('INVENTORY_OPENING',        'Enter opening stock',     'PHARMACY', 'INVENTORY', 'Enter opening stock with new batches',                              'STORE', FALSE),
    ('INVENTORY_ADJUST',         'Adjust stock',            'PHARMACY', 'INVENTORY', 'Create stock adjustments, write-offs and stock counts',             'STORE', FALSE),
    ('INVENTORY_APPROVE',        'Approve stock changes',   'PHARMACY', 'INVENTORY', 'Approve or reject stock adjustments, write-offs and counts',        'STORE', FALSE),
    ('INVENTORY_TRANSFER',       'Transfer stock',          'PHARMACY', 'INVENTORY', 'Transfer stock from this store to another store',                   'STORE', FALSE);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.category = 'INVENTORY' AND p.module_code = 'PHARMACY'
WHERE r.code IN ('OWNER', 'ORG_ADMIN', 'STORE_MANAGER');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('INVENTORY_VIEW', 'INVENTORY_VALUATION_VIEW')
WHERE r.code = 'ACCOUNTANT';

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'INVENTORY_VIEW'
WHERE r.code = 'BILLING_OPERATOR';

-- Configuration ----------------------------------------------------------------
INSERT INTO configuration_definitions
    (config_key, module_code, category, name, description, data_type, allowed_values, min_value, max_value,
     validation_regex, default_value, allowed_scopes, user_overridable, is_sensitive, required_permission, display_order)
VALUES
('inventory.allow_self_approval', 'PHARMACY', 'INVENTORY', 'Allow self-approval', 'Whether the creator of a stock adjustment may approve it', 'BOOLEAN',
 NULL, NULL, NULL, NULL, 'false', ARRAY['PLATFORM','ORGANIZATION','STORE'], FALSE, FALSE, 'CONFIG_MANAGE', 60),
('inventory.opening_prefix', 'PHARMACY', 'INVENTORY', 'Opening stock number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"OPN"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 70),
('inventory.adjustment_prefix', 'PHARMACY', 'INVENTORY', 'Adjustment number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"ADJ"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 80),
('inventory.write_off_prefix', 'PHARMACY', 'INVENTORY', 'Write-off number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"WOF"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 90),
('inventory.count_prefix', 'PHARMACY', 'INVENTORY', 'Stock count number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"CNT"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 100),
('inventory.transfer_prefix', 'PHARMACY', 'INVENTORY', 'Transfer number prefix', NULL, 'STRING',
 NULL, NULL, NULL, '^[A-Z0-9]{0,10}$', '"TRF"', ARRAY['PLATFORM','ORGANIZATION'], FALSE, FALSE, 'CONFIG_MANAGE', 110);

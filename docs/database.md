# Database Design (PostgreSQL)

Conventions: UUID primary keys (`gen_random_uuid()`), `TIMESTAMPTZ` stored in UTC,
`NUMERIC(18,2/4)` for money, `created_at/updated_at/created_by/updated_by` audit columns, a
`version BIGINT` column for optimistic locking on mutable tables, `tenant_id` on every
tenant-owned table, CHECK constraints for enumerations and Indian identifiers, and composite
foreign keys that keep children inside their parent's tenant and organization.

Migrations live in `backend/src/main/resources/db/migration` and are applied by Flyway on startup.
The baseline was rewritten during the simplification (see `simplification-report.md`); databases
created with the earlier V1–V11 must be recreated.

| Migration | Content |
|---|---|
| V1 | pgcrypto, `tenants`, `module_definitions`, `subscription_plans` (limits: stores, users, storage), `subscription_plan_modules`, `tenant_subscriptions` (period history, per-tenant limit overrides, notes), `subscription_payments` (append-only), `subscription_reminders` |
| V2 | `users`, `user_profiles`, `permissions` (`scope_level`, `is_read_only`), `roles` (built-in only), `role_permissions`, `password_reset_tokens`, `account_setup_tokens`, `login_audit_logs` |
| V3 | `organizations` (one per tenant; legal name, PAN, business type, address, invoice terms), `organization_gst_registrations`, `organization_members`, `stores`, `store_members`, `user_roles`, `user_store_roles`, `organization_invitations` |
| V4 | `configuration_definitions`, `configuration_values`, `store_settings`, `organization_modules`, `number_sequences` |
| V5 | `audit_logs` (append-only trigger), `attachments`, `notification_templates`, `notifications`, `import_jobs`, `export_jobs` |
| V6 | `spring_session`, `spring_session_attributes` |
| V7 | reference data: modules (PLATFORM, PHARMACY, ACCOUNTING), permissions, built-in roles and grants, configuration definitions, notification templates. No plan is seeded: platform administrators create plans |
| V8 | pharmacy master data: `units`, `tax_categories`, `product_categories`, `manufacturers`, `products`, `product_barcodes`, `store_product_settings`, `customers`, `suppliers`; function `provision_pharmacy_master_data`; PHARMACY permissions and grants; master data configuration keys |

## ER diagram: platform, hierarchy and security

```mermaid
erDiagram
    tenants ||--o{ tenant_subscriptions : has
    tenant_subscriptions ||--o{ subscription_payments : "paid by"
    tenant_subscriptions ||--o{ subscription_reminders : "reminded"
    users ||--o{ account_setup_tokens : "set-password link"
    subscription_plans ||--o{ tenant_subscriptions : "subscribed as"
    subscription_plans ||--o{ subscription_plan_modules : includes
    module_definitions ||--o{ subscription_plan_modules : ""
    module_definitions ||--o{ permissions : "module_code"
    module_definitions ||--o{ organization_modules : ""

    tenants ||--|| organizations : "exactly one"
    users ||--o{ organizations : "owner_user_id"
    organizations ||--o{ organization_members : ""
    users ||--o{ organization_members : ""
    organizations ||--o{ organization_invitations : "invites"
    roles ||--o{ organization_invitations : "initial role"
    organizations ||--o{ organization_modules : enables
    organizations ||--o{ organization_gst_registrations : "GSTINs (one per state)"
    organizations ||--o{ stores : ""
    organization_gst_registrations |o--o{ stores : "billing GSTIN"
    stores ||--|| store_settings : "receipt profile"
    stores ||--o{ store_members : ""

    users ||--|| user_profiles : ""
    roles ||--o{ role_permissions : ""
    permissions ||--o{ role_permissions : ""
    users ||--o{ user_roles : ""
    organizations ||--o{ user_roles : "organization level"
    roles ||--o{ user_roles : ""
    users ||--o{ user_store_roles : ""
    stores ||--o{ user_store_roles : "store level"
    roles ||--o{ user_store_roles : ""
    users ||--o{ password_reset_tokens : ""
    users |o--o{ login_audit_logs : ""

    configuration_definitions ||--o{ configuration_values : "scoped overrides"
    tenants ||--o{ number_sequences : ""

    tenants {
        uuid id PK
        varchar code UK
        varchar name
        varchar status "ACTIVE|SUSPENDED|CLOSED"
    }
    organizations {
        uuid id PK
        uuid tenant_id FK "UNIQUE: one per tenant"
        varchar name
        varchar legal_name
        varchar pan "CHECK PAN format"
        varchar business_type
        text invoice_terms
        varchar status
        uuid owner_user_id FK
    }
    organization_gst_registrations {
        uuid id PK
        uuid organization_id FK
        varchar gstin "CHECK format, UK"
        varchar state_code "= gstin[1..2]"
        bool is_primary "one per organization"
    }
    stores {
        uuid id PK
        uuid tenant_id FK
        uuid organization_id FK
        uuid gst_registration_id FK "same organization"
        varchar code "UK per organization"
        varchar store_type "RETAIL|WHOLESALE"
        varchar state_code
    }
    users {
        uuid id PK
        varchar email "UK lower(email)"
        varchar password_hash "BCrypt"
        varchar status
        bool is_platform_admin
    }
    roles {
        uuid id PK
        varchar code UK
        varchar scope_level "ORGANIZATION|STORE"
        varchar status "ACTIVE|INACTIVE"
        int sort_order
    }
    permissions {
        uuid id PK
        varchar code UK
        varchar module_code FK
        varchar scope_level "ORGANIZATION|STORE"
        bool is_read_only "kept after the subscription ends"
    }
    organization_invitations {
        uuid id PK
        uuid tenant_id
        uuid organization_id FK "with tenant_id"
        varchar email "one PENDING per org"
        varchar token_hash UK "SHA-256"
        uuid role_id FK
        varchar scope_type "ORGANIZATION|STORE"
        uuid scope_id "NULL for ORGANIZATION"
        varchar status "PENDING|ACCEPTED|CANCELLED|EXPIRED"
        timestamptz expires_at
    }
    configuration_values {
        uuid id PK
        uuid definition_id FK
        varchar scope_type "PLATFORM|ORGANIZATION|STORE|USER"
        uuid scope_id
        jsonb value
    }
```

## ER diagram: system tables

```mermaid
erDiagram
    tenants ||--o{ attachments : ""
    attachments |o--o{ import_jobs : "source / error report"
    attachments |o--o{ export_jobs : "result"
    users ||--o{ notifications : receives
    notification_templates }o--o| tenants : "tenant override"
    spring_session ||--o{ spring_session_attributes : ""
    audit_logs {
        uuid id PK
        uuid tenant_id
        uuid organization_id
        uuid store_id
        uuid actor_user_id
        varchar category "SECURITY|AUTH|CONFIGURATION|DATA|SYSTEM"
        varchar action
        varchar outcome "SUCCESS|DENIED|FAILURE"
        jsonb before_data
        jsonb after_data
        jsonb details
    }
    spring_session {
        char primary_id PK
        char session_id UK
        bigint expiry_time
        varchar principal_name "user id (index)"
    }
```

## Key constraints and indexes

| Table | Constraint / index | Purpose |
|---|---|---|
| `organizations` | `UNIQUE (tenant_id)`; `UNIQUE (id, tenant_id)` | one business per tenant; target of composite FKs |
| `organization_gst_registrations` | GSTIN regex CHECK; `state_code = substring(gstin,1,2)`; `UNIQUE (gstin)`; partial unique `(organization_id, state_code) WHERE ACTIVE`; partial unique primary per organization; `UNIQUE (id, organization_id)` | one active GSTIN per state; a GSTIN is registered once |
| `stores` | FK `(organization_id, tenant_id)`, `(gst_registration_id, organization_id)`; `UNIQUE (organization_id, code)` | a store's GSTIN belongs to its organization (the state match is checked by `StoreService`) |
| `*_members` | `UNIQUE (parent, user_id)`; index on `user_id` | membership lookups per request |
| `user_roles`, `user_store_roles` | `UNIQUE (scope, user, role)`; index `(user_id, scope)` | permission query |
| `roles` | `UNIQUE (code)` | built-in roles only |
| `configuration_values` | partial unique `(definition_id, scope_type, scope_id)` and `(definition_id)` for PLATFORM | one value per scope |
| `subscription_payments` | UPDATE/DELETE trigger | payments are never edited |
| `number_sequences` | `UNIQUE (tenant_id, sequence_key, scope_type, scope_id, period_key)`; scope ORGANIZATION, STORE or GST_REGISTRATION | row lock per sequence |
| `audit_logs` | indexes `(organization_id, created_at DESC)`, `(tenant_id, created_at DESC)`, `(entity_type, entity_id)`, `(actor_user_id, created_at DESC)`; UPDATE/DELETE trigger | immutable trail |
| `users` | unique `lower(email)` | case-insensitive login |

The PAN rule (all GSTINs of an organization share its PAN) is enforced by `OrganizationService`:
the first GSTIN sets the PAN when it is empty, and later GSTINs or PAN changes must match.

## Immutability and history

* `audit_logs` and `subscription_payments` cannot be updated or deleted (triggers).
* `stock_movements` is insert-only (trigger `trg_stock_movements_immutable`). Batch quantities and
  `stock_balances` change only together with a movement row, in the same transaction.
* Posted business documents follow the same rule: corrections are new documents (adjustments or
  reversals), never in-place edits.

## ER diagram: pharmacy master data (V8)

```mermaid
erDiagram
    organizations ||--o{ units : ""
    organizations ||--o{ tax_categories : ""
    organizations ||--o{ product_categories : ""
    product_categories |o--o{ product_categories : "parent (2 levels)"
    organizations ||--o{ manufacturers : ""
    organizations ||--o{ products : "shared catalogue"
    manufacturers |o--o{ products : ""
    product_categories |o--o{ products : ""
    units ||--o{ products : "pack / base unit"
    tax_categories ||--o{ products : "GST"
    products ||--o{ product_barcodes : ""
    products ||--o{ store_product_settings : ""
    stores ||--o{ store_product_settings : "overrides"
    organizations ||--o{ customers : ""
    organizations ||--o{ suppliers : ""
    products {
        uuid id PK
        uuid organization_id FK
        varchar code "UK per organization"
        varchar name
        varchar generic_name
        int units_per_pack
        varchar hsn_code "4, 6 or 8 digits"
        numeric mrp "per pack"
        numeric selling_price "CHECK <= mrp"
        varchar schedule "NONE|G|H|H1|X|NARCOTIC"
        bool prescription_required "CHECK for H/H1/X/NARCOTIC"
    }
    tax_categories {
        varchar code "UK per organization"
        varchar tax_type "TAXABLE|NIL_RATED|EXEMPT|NON_GST"
        numeric gst_rate "CGST = SGST = rate/2, IGST = rate"
        numeric cess_rate
    }
    product_barcodes {
        varchar barcode "UK per organization"
        varchar barcode_type "EAN13|EAN8|UPC|INTERNAL|OTHER"
        bool is_primary "one per product"
    }
    store_product_settings {
        uuid store_id FK
        uuid product_id FK "UK (store, product)"
        numeric selling_price "NULL = catalogue price"
        numeric min_stock
        numeric reorder_level
        bool is_active
    }
    customers {
        varchar code "UK per organization"
        varchar mobile "UK per organization"
        varchar gstin "UK per organization"
        numeric credit_limit
        numeric opening_balance
    }
    suppliers {
        varchar code "UK per organization"
        varchar gstin "UK per organization"
        varchar pan "= PAN in GSTIN"
        int credit_days
    }
```

All master tables reference their organization by composite foreign key, and child references
(`products` → units, tax category, manufacturer, category; barcodes and store settings →
product) use `(id, organization_id)`, so a record can never point to another organization's
master data. Default units and tax categories come from `provision_pharmacy_master_data`.

## ER diagram: inventory (V9)

```mermaid
erDiagram
    stores ||--o{ stock_batches : "stock location"
    products ||--o{ stock_batches : ""
    suppliers |o--o{ stock_batches : ""
    stores ||--o{ stock_balances : ""
    products ||--o{ stock_balances : "UK (store, product)"
    stock_batches ||--o{ stock_movements : ""
    stores ||--o{ inventory_documents : ""
    stores |o--o{ inventory_documents : "transfer target"
    inventory_documents ||--o{ inventory_document_lines : ""
    stock_batches |o--o{ inventory_document_lines : ""
    inventory_document_lines ||--o{ stock_movements : "reference_line_id"
    stock_batches {
        varchar batch_no "UK (store, product, upper(batch_no))"
        date expiry_date
        numeric mrp
        numeric cost_price "per pack, FIFO valuation"
        numeric quantity_received
        numeric quantity_available "CHECK >= 0"
    }
    stock_balances {
        numeric quantity "sum of the batches"
        numeric avg_cost "moving weighted average"
    }
    stock_movements {
        bigint seq "identity, ledger order"
        varchar movement_type
        numeric quantity "signed, not 0"
        numeric unit_cost
        numeric batch_balance_after
        numeric product_balance_after
        uuid reference_line_id "UK with reference_type and batch_id"
    }
    inventory_documents {
        varchar doc_type "OPENING|ADJUSTMENT|WRITE_OFF|COUNT|TRANSFER"
        varchar doc_no "UK (store, type, number), numbered per financial year"
        varchar status "DRAFT|PENDING_APPROVAL|POSTED|REJECTED|CANCELLED"
    }
```

V9 adds `uq_stores_id_org (id, organization_id)` so store references use the composite-FK
pattern. The store is the stock location; there are no warehouse tables.

## ER diagram: purchase (V10)

```mermaid
erDiagram
    suppliers ||--o{ purchase_orders : ""
    purchase_orders ||--o{ purchase_order_lines : ""
    suppliers ||--o{ purchase_invoices : ""
    purchase_orders |o--o{ purchase_invoices : "received by"
    purchase_invoices ||--o{ purchase_invoice_lines : ""
    purchase_order_lines |o--o{ purchase_invoice_lines : ""
    purchase_invoice_lines |o--|| stock_batches : "batch (on posting)"
    purchase_invoices ||--o{ purchase_returns : "debit notes"
    purchase_returns ||--o{ purchase_return_lines : ""
    purchase_invoice_lines ||--o{ purchase_return_lines : ""
    suppliers ||--o{ supplier_payments : ""
    supplier_payments ||--o{ supplier_payment_allocations : ""
    purchase_invoices ||--o{ supplier_payment_allocations : ""
    suppliers ||--o{ supplier_ledger_entries : "insert-only"
    purchase_invoices {
        varchar doc_no "UK (store, number), per financial year"
        varchar supplier_invoice_no "UK per supplier unless cancelled/rejected"
        varchar tax_mode "INTRA|INTER"
        numeric net_amount "rounded to the rupee"
        numeric paid_amount "CHECK <= net_amount"
        numeric returned_amount
        varchar status "DRAFT|PENDING_APPROVAL|POSTED|REJECTED|CANCELLED"
    }
    purchase_invoice_lines {
        numeric quantity
        numeric free_quantity
        numeric rate "per pack"
        numeric taxable_amount
        numeric gst_rate "rate posted with"
        numeric cost_price "taxable / (qty + free)"
        numeric returned_quantity "CHECK <= qty + free"
    }
    supplier_ledger_entries {
        bigint seq
        varchar entry_type "INVOICE|RETURN|PAYMENT|PAYMENT_CANCELLED"
        numeric debit
        numeric credit "exactly one of debit/credit > 0"
    }
```

`supplier_ledger_entries` is insert-only (trigger `trg_supplier_ledger_immutable`); the balance is the
supplier's opening balance plus credits minus debits. Each invoice, return and payment writes one
entry (`UNIQUE (entry_type, reference_id)`).

## ER diagram: sales (V11)

```mermaid
erDiagram
    stores ||--o{ sales_invoices : ""
    customers |o--o{ sales_invoices : "optional (walk-in otherwise)"
    sales_invoices ||--o{ sales_invoice_lines : ""
    stock_batches ||--o{ sales_invoice_lines : "batch sold"
    sales_invoices ||--o{ sales_invoice_payments : "tenders"
    sales_invoices ||--o{ sales_returns : "credit notes"
    sales_returns ||--o{ sales_return_lines : ""
    sales_invoice_lines ||--o{ sales_return_lines : ""
    customers ||--o{ customer_receipts : ""
    customer_receipts ||--o{ customer_receipt_allocations : ""
    sales_invoices ||--o{ customer_receipt_allocations : ""
    customers ||--o{ customer_ledger_entries : "insert-only"
    sales_invoices {
        varchar invoice_no "UK (store, number); prefix/FY/number per store or GST registration"
        uuid client_request_id "UK (store, id): idempotent posting"
        varchar tax_mode "INTRA|INTER (B2B customer in another state)"
        varchar pricing_mode "TAX_INCLUSIVE|TAX_EXCLUSIVE"
        bool prescription_confirmed
        numeric net_amount "= paid_amount + credit_amount"
        numeric credit_amount "settled by received + credited"
    }
    sales_invoice_lines {
        numeric quantity "whole packs"
        numeric unit_price "batch selling price <= MRP"
        numeric cost_price "batch cost at sale"
        bool manual_batch "not the FEFO batch"
        numeric returned_quantity "CHECK <= quantity"
    }
    customer_ledger_entries {
        varchar entry_type "INVOICE|CREDIT_NOTE|RECEIPT|RECEIPT_CANCELLED"
        numeric debit "credit sale"
        numeric credit "credit note, receipt"
    }
```

`customer_ledger_entries` is insert-only (trigger `trg_customer_ledger_immutable`); a customer's balance is
their opening balance plus debits minus credits.

## Pharmacy tables (next phases)

Accounting and GST return tables are added in their phase migrations (V12+), each with
`tenant_id` and `store_id` (or `organization_id` / `gst_registration_id` for organization-wide
ledgers and GST returns) using the same composite-FK pattern. Purchases and sales post stock
through `StockLedgerService` (PURCHASE, PURCHASE_RETURN, SALE, SALE_RETURN).

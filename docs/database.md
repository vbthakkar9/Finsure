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
* Posted business documents (Phase 6+) follow the same rule: corrections are reversal records,
  never in-place edits. Stock and ledger tables will be insert-only movement tables with
  balances maintained transactionally.

## Pharmacy tables (next phases)

Product master, customers, suppliers, purchase, sales, batches, stock movements/balances,
GST and accounting tables are added in their phase migrations (V8+), each with `tenant_id` and
`store_id` (or `organization_id` / `gst_registration_id` for organization-wide ledgers and GST
returns) using the same composite-FK pattern. The store is the stock location.

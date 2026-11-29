# Database Design (PostgreSQL)

Conventions: UUID primary keys (`gen_random_uuid()`), `TIMESTAMPTZ` stored in UTC,
`NUMERIC(18,2/4)` for money, `created_at/updated_at/created_by/updated_by` audit columns, a
`version BIGINT` column for optimistic locking on mutable tables, `tenant_id` on every
tenant-owned table, CHECK constraints for enumerations and Indian identifiers, and composite
foreign keys that keep children inside their parent's tenant and organization.

Migrations live in `backend/src/main/resources/db/migration` and are applied by Flyway on startup.

| Migration | Content |
|---|---|
| V1 | pgcrypto, `tenants`, `module_definitions`, `feature_definitions`, `subscription_plans`, `subscription_plan_modules`, `tenant_subscriptions` |
| V2 | `users`, `user_profiles`, `permissions`, `roles`, `role_permissions`, `password_reset_tokens`, `login_audit_logs` |
| V3 | `organizations`, `organization_members`, `companies`, `company_gst_registrations`, `company_members`, `stores`, `store_members`, `branches`, `warehouses`, `user_roles`, `user_company_roles`, `user_store_roles` |
| V4 | `configuration_definitions`, `configuration_values`, `tenant_settings`, `organization_settings`, `company_settings`, `store_settings`, `organization_modules`, `number_sequences` |
| V5 | `audit_logs` (append-only trigger), `attachments`, `notification_templates`, `notifications`, `import_jobs`, `export_jobs` |
| V6 | `spring_session`, `spring_session_attributes` |
| V7 | reference data: modules, features, permissions, system roles and grants, trial plan, configuration definitions, notification templates |
| V8 | `organization_invitations` (Phase 2) |
| V9 | `permissions.scope_level` (grantable role level) and its values, removal of organization-only `USER_VIEW` from company/store system roles, `security.invitation_ttl_hours`, `INVITATION` template, `PASSWORD_CHANGED` login event |
| V10 | `organization_features` (per-organization feature switches over `feature_definitions`), `MODULE_MANAGE` permission (OWNER, ORG_ADMIN), audit-switch description (Phase 3) |
| V11 | platform administration: `subscription_payments` (append-only), `subscription_reminders`, `account_setup_tokens`, `permissions.is_read_only`, `tenant_subscriptions.notes` (the one-active-row index is dropped: a tenant now has a history of periods), new configuration keys and templates, `ACCOUNT_SETUP_COMPLETED` login event, trials retired |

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
    module_definitions ||--o{ feature_definitions : ""
    module_definitions ||--o{ permissions : "module_code"
    module_definitions ||--o{ organization_modules : ""

    tenants ||--o{ organizations : owns
    users ||--o{ organizations : "owner_user_id"
    organizations ||--o{ organization_members : ""
    users ||--o{ organization_members : ""
    organizations ||--o{ organization_invitations : "invites"
    roles ||--o{ organization_invitations : "initial role"
    feature_definitions ||--o{ organization_features : ""
    organizations ||--o{ organization_features : switches
    organizations ||--o{ organization_modules : enables
    organizations ||--|| organization_settings : profile
    organizations ||--o{ companies : ""
    companies ||--|| company_settings : profile
    companies ||--o{ company_gst_registrations : "GSTINs"
    companies ||--o{ company_members : ""
    companies ||--o{ stores : ""
    company_gst_registrations |o--o{ stores : "billing GSTIN"
    stores ||--|| store_settings : profile
    stores ||--o{ store_members : ""
    stores ||--o{ branches : "optional"
    stores ||--o{ warehouses : "optional"

    users ||--|| user_profiles : ""
    roles ||--o{ role_permissions : ""
    permissions ||--o{ role_permissions : ""
    organizations |o--o{ roles : "custom roles"
    users ||--o{ user_roles : ""
    organizations ||--o{ user_roles : "org scope"
    roles ||--o{ user_roles : ""
    users ||--o{ user_company_roles : ""
    companies ||--o{ user_company_roles : "company scope"
    roles ||--o{ user_company_roles : ""
    users ||--o{ user_store_roles : ""
    stores ||--o{ user_store_roles : "store scope"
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
        uuid tenant_id FK
        varchar name
        varchar status
        uuid owner_user_id FK
    }
    companies {
        uuid id PK
        uuid tenant_id FK
        uuid organization_id FK
        varchar name "unique per org (ci)"
        varchar pan "CHECK PAN format"
        varchar business_type
    }
    company_gst_registrations {
        uuid id PK
        uuid company_id FK
        varchar gstin "CHECK format, UK per tenant"
        varchar state_code "= gstin[1..2]"
        bool is_primary "one per company"
    }
    stores {
        uuid id PK
        uuid tenant_id FK
        uuid organization_id FK
        uuid company_id FK
        uuid gst_registration_id FK "same company"
        varchar code "UK per org"
        bool warehouse_enabled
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
        uuid tenant_id "NULL = system"
        uuid organization_id "NULL = system"
        varchar code
        varchar scope_level "ORGANIZATION|COMPANY|STORE"
        varchar status "ACTIVE|INACTIVE"
    }
    permissions {
        uuid id PK
        varchar code UK
        varchar module_code FK
        varchar scope_level "narrowest grantable role level"
    }
    organization_invitations {
        uuid id PK
        uuid tenant_id
        uuid organization_id FK "with tenant_id"
        varchar email "one PENDING per org"
        varchar token_hash UK "SHA-256"
        uuid role_id FK
        varchar scope_type "ORGANIZATION|COMPANY|STORE"
        uuid scope_id "NULL for ORGANIZATION"
        varchar status "PENDING|ACCEPTED|CANCELLED|EXPIRED"
        timestamptz expires_at
        uuid invited_by FK
        uuid accepted_user_id FK
    }
    configuration_values {
        uuid id PK
        uuid definition_id FK
        varchar scope_type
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
        uuid company_id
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
| `organizations` | `UNIQUE (id, tenant_id)` | target of composite FKs (tenant consistency) |
| `companies` | FK `(organization_id, tenant_id)`; `UNIQUE (id, organization_id)`, `(id, tenant_id)`; unique `lower(name)` per org | |
| `stores` | FK `(company_id, organization_id)`, `(organization_id, tenant_id)`, `(gst_registration_id, company_id)`; `UNIQUE (organization_id, code)` | a store's GSTIN must belong to its company |
| `company_gst_registrations` | GSTIN regex CHECK, `state_code = substring(gstin,1,2)`, `UNIQUE (tenant_id, gstin)`, partial unique primary per company | registrations stay independent |
| `*_members` | `UNIQUE (parent, user_id)`; index on `user_id` | membership lookups per request |
| `user_*_roles` | `UNIQUE (scope, user, role)`; index `(user_id, scope)` | permission query |
| `roles` | partial unique `code` for system roles, `(organization_id, code)` for custom roles; CHECK system ⇔ no tenant/org | |
| `configuration_values` | partial unique `(definition_id, scope_type, scope_id)` and `(definition_id)` for PLATFORM | one value per scope |
| `tenant_subscriptions` | partial unique current subscription per tenant | |
| `number_sequences` | `UNIQUE (tenant_id, sequence_key, scope_type, scope_id, period_key)` | row lock per sequence |
| `audit_logs` | indexes `(organization_id, created_at DESC)`, `(tenant_id, created_at DESC)`, `(entity_type, entity_id)`, `(actor_user_id, created_at DESC)`; UPDATE/DELETE trigger | immutable trail |
| `users` | unique `lower(email)` | case-insensitive login |

## Immutability and history

* `audit_logs` cannot be updated or deleted (trigger `trg_audit_logs_immutable`).
* Posted business documents (Phase 6+) follow the same rule: corrections are reversal records,
  never in-place edits. Stock and ledger tables will be insert-only movement tables with
  balances maintained transactionally.

## Pharmacy tables (next phases)

Product master, customers, suppliers, purchase, sales, batches, stock movements/balances,
GST and accounting tables are added in their phase migrations (V8+), each with `tenant_id` and
`store_id` (or `company_id` for company-scoped ledgers) using the same composite-FK pattern.

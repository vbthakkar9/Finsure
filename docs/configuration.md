# Configuration Engine

Business behaviour is configuration-driven. Definitions are reference data (Flyway V7, later
module migrations add their own). Values are overrides at a scope.

## Tables

* `configuration_definitions`: key, module, category, data type (`STRING`, `INTEGER`, `DECIMAL`,
  `BOOLEAN`, `ENUM`, `JSON`), constraints (allowed values, min/max, regex), `default_value`,
  `allowed_scopes`, `user_overridable`, `is_sensitive`, `required_permission`.
* `configuration_values`: (definition, scope_type, scope_id) → JSONB value, versioned and audited.
* Structured profile data is not inherited and lives on its own record: the organization
  (address, contact, legal details, invoice terms) and `store_settings` (receipt header/footer,
  pharmacist).

## Inheritance

```mermaid
flowchart LR
    U[USER<br/>only if user_overridable] --> S[STORE] --> O[ORGANIZATION] --> P[PLATFORM] --> D[definition default]
```

The first scope that (a) is allowed by the definition, (b) exists in the current context and
(c) has a stored value wins. The response tells the UI where a value comes from (`source`).
`ConfigurationResolver` is a pure function covered by `ConfigurationResolverTest`.

Identity-related settings (password policy, session timeout, concurrent sessions) are
**platform-only** because a user can belong to several organizations.

## Writing values

`PUT /api/v1/configurations/{scope}/{scopeId}/{key}` with `{"value": ...}`
(`scopeId` = `platform` for PLATFORM, the user's own id for USER).

1. The scope must be in `allowed_scopes` (USER also requires `user_overridable`).
2. Authorization at the **target** scope: `required_permission` (default `CONFIG_MANAGE`) on that
   organization or store, platform admin for PLATFORM, and only yourself for USER.
3. The value is validated against the data type and constraints.
4. The change is written to `audit_logs` with before/after values, in the same transaction.

`DELETE` on the same path removes the override, so the inherited value applies again.

Optional conflict check (Phase 3): send `expectedVersion` (body for `PUT`, query parameter for
`DELETE`) with the version of the override at that level as last read, or `-1` when none existed.
A mismatch returns 409 `CONFIG_CONFLICT`. Without it, the last write wins.

Settings belong to a module (`module_code`). Settings of a module that is not enabled for the
organization are omitted from reads and rejected on write (`MODULE_DISABLED`). Core (PLATFORM)
settings are always available.

Auditing (step 4): sensitive settings are always audited; other settings while
`audit.configuration_changes_enabled` resolves to true for the changed level (default true).

## Administration API (Phase 3)

| Endpoint | Purpose |
|---|---|
| `GET /configurations/view?scope=&scopeId=` | every setting as seen at an explicit organization or store (or PLATFORM), with `source`, `settableHere`, `overriddenHere`, `version`, `canEdit`. Independent of the context headers |
| `GET /configurations/keys/{key}/chain?scope=&scopeId=` | value stored at each level (platform → organization → store), who changed it and when, and which level wins |
| `GET /configurations/history?scope=&scopeId=[&key=]` | change history from `audit_logs`: one level, or with `key` that key across the chain (platform rows only for platform administrators) |

The Settings page uses these: the "Configure" picker selects the level (the organization or a
store) without changing the top-bar selection. Platform administrators get a separate
"Platform settings" page. Personal preferences (user-overridable keys) are edited on My profile.

## Modules

* `PUT /organizations/{id}/modules/{code}` `{enabled}`: modules in the plan can be switched by
  `MODULE_MANAGE`; core modules are always on, planned modules cannot be enabled. Data is kept.

Feature switches were removed in the simplification; a behaviour that needs to vary per business
is a configuration key.

## Profile settings (not inherited)

* `GET/PUT /stores/{id}/settings`: receipt header and footer, pharmacist name and registration
  number (`STORE_VIEW` / `STORE_MANAGE`).
* `GET/PUT /organizations/{id}`: profile, legal name, PAN, business type, registered address,
  contact, invoice terms (`ORG_VIEW` / `ORG_MANAGE`). GST registrations:
  `GET/POST /organizations/{id}/gst-registrations`, `POST .../{registrationId}/make-primary`.

Both use optimistic `version` and are audited.

## Reading values

* `GET /api/v1/configurations/effective`: all keys for the selected context (`CONFIG_VIEW`).
* `GET /api/v1/me/preferences`: GENERAL keys (currency, time zone, formats) for any member.
* In code: `configurationService.getBoolean("inventory.negative_stock_allowed", ConfigChain.of(ctx))`.

Values are read from the database each time (no cache), so changes apply immediately.

## Seeded keys (V7)

| Category | Keys |
|---|---|
| General | `general.currency`, `general.timezone`, `general.date_format`, `general.number_format`, `general.financial_year_start_month` |
| Billing | `billing.invoice_prefix`, `billing.invoice_sequence_scope`, `billing.invoice_number_padding`, `billing.print_format`, `billing.pricing_mode`, `billing.max_discount_percent`, `billing.round_off_rule`, `billing.payment_methods`, `billing.credit_sales_enabled` |
| Inventory | `inventory.negative_stock_allowed`, `inventory.valuation_method`, `inventory.batch_selection`, `inventory.expiry_alert_days`, `inventory.adjustment_requires_approval` |
| Purchase | `purchase.approval_required`, `purchase.free_quantity_enabled`, `purchase.return_window_days`, `purchase.default_credit_days` |
| GST | `gst.tax_calculation`, `gst.cess_enabled` |
| Security | `security.password_min_length`, `security.password_require_mixed`, `security.session_timeout_minutes`, `security.max_concurrent_sessions`, `security.password_reset_token_minutes`, `audit.configuration_changes_enabled` |
| Other | `security.invitation_ttl_hours`, `security.account_setup_ttl_hours`, `subscription.reminder_days` (platform only) |
| Master data (V8) | `product.code_prefix` (PRD), `customer.code_prefix` (CUS), `supplier.code_prefix` (SUP), `gst.hsn_min_digits` (4, 6 or 8); platform or organization level |

SaaS limits (maximum stores, users and storage, enabled modules) come from the
subscription plan (`subscription_plans`, `subscription_plan_modules`), with per-tenant overrides
on `tenant_subscriptions`.

## Number sequences

`number_sequences` + `NumberSequenceService.next(...)` provide gap-free numbering per
(tenant, key, scope, period) under a row lock, inside the caller's transaction. Store codes use
it today, as do product, customer and supplier codes (prefix from the `*.code_prefix` keys) and
in-store EAN-13 barcodes (key `BARCODE`). Invoice numbering (Phase 7) will combine it with `billing.invoice_prefix`,
`billing.invoice_sequence_scope` and the financial year.

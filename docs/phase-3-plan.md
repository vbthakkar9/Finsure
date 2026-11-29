# Phase 3 Plan: Configuration Engine (spec §20)

Status: **implemented** (see `docs/phase-3-report.md`) · Prepared: 2026-11-29 · Baseline: commit `bfb8a5e` (Phase 2)

## 1. Goal and scope

Phase 1 already built the engine itself: definitions and values (V4/V7), inheritance
(`ConfigurationResolver`), scoped writes with authorization at the target level, validation and
audit rows. Phase 3 makes it administrable and connects it to modules and features.

| Spec item | Before Phase 3 | Phase 3 work |
|---|---|---|
| Platform configuration | API only (platform admin) | Platform settings page for platform administrators |
| Organization / company / store configuration | Edited only through the top-bar context | Level picker: configure any organization, company or store explicitly |
| Configuration inheritance | Resolved, source shown | Per-setting inheritance chain (value at each level, who and when, which wins) |
| Configuration administration UI | One table, one edit dialog | Category tabs, details drawer, history, conflict protection, "use inherited value" |
| Audit configuration changes | Always written; `audit.configuration_changes_enabled` unused | History view; the switch now controls non-sensitive settings (sensitive always audited) |
| Module enablement | Read-only list | Enable/disable plan modules, feature switches enforced by the backend |

Also: store receipt profile and company profile (address, invoice terms), which existed as
tables without API or UI; personal preferences on My profile.

Out of scope: super admin console (tenants, plans, platform dashboard; still a separate phase),
SMTP, plan-level feature access (Phase 10), pharmacy modules (Phases 4–8). CSRF, session fixation
protection and rate limiting stay excluded by the spec.

## 2. Business rules

1. A setting can be overridden only at the levels its definition allows; USER only when
   user-overridable. The most specific level with a value wins, else the definition default.
2. Viewing a level requires `CONFIG_VIEW` there; changing a setting requires its
   `required_permission` there. Platform level: platform administrators only.
3. Writes may carry `expectedVersion` (-1 = no override existed); a mismatch is a 409 conflict.
4. Settings of a module not enabled for the organization are hidden and cannot be written.
5. Modules: only available, non-core modules included in the tenant's plan can be enabled
   (`MODULE_MANAGE`). Disabling keeps data; the module's permissions stop applying on the next request.
6. Features follow their module. Off means: no additional company (`MULTI_COMPANY`), no new or
   reactivated branches (`BRANCHES`), no warehouse mode or new/reactivated warehouses (`WAREHOUSES`).
7. Sensitive settings are always audited; others while `audit.configuration_changes_enabled` is on.

## 3. Architecture decisions

* `ModuleAccess` (organization package) is the single read-side check for modules and features,
  always from the database. `ModuleService` handles switching and auditing.
* Administration reads live in `ConfigurationService` and reuse `authorize()`, the resolver and
  the existing value queries. History reads the existing `audit_logs` rows (no new history table).
* `MODULE_MANAGE` is a new permission so that module switching does not require
  `SUBSCRIPTION_MANAGE` (reserved for plan changes in Phase 10).

## 4. Database changes

V10: `organization_features`, `MODULE_MANAGE` (OWNER, ORG_ADMIN), audit-switch description.

## 5. API contracts

See `docs/configuration.md` (administration API, modules and features, profile settings).

## 6. Frontend screens

Settings (level picker, category tabs, details drawer with chain and history, edit with conflict
handling), Platform settings (platform administrators), Organization → Modules and features,
My profile → Preferences, Store → Receipt tab, Company → Registered address and invoice terms,
feature-aware actions in stores, companies and onboarding.

## 7. Test plan

Backend: `ConfigurationAdminIT`, `ModuleEnablementIT`, `FeatureFlagIT`, `ProfileSettingsIT`,
`ConfigVersionCheckTest`. Frontend: level picker, chain drawer, conflict message, module switch
locks. Playwright `configuration.spec.ts`.

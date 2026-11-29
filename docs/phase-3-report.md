# Phase 3 Report: Configuration Engine (spec §20)

Date: 2026-11-29 · Plan: [phase-3-plan.md](phase-3-plan.md) · Environment: Windows 10, OpenJDK 21.0.2,
PostgreSQL 18, Node 26.13, Gradle 8.14.3 (wrapper)

## Business requirements covered

| Spec item | Delivered |
|---|---|
| Platform configuration | Platform settings page (platform administrators); `GET /configurations/view?scope=PLATFORM` |
| Organization, company, store configuration | Settings page "Configure" picker: any organization, company or store the user can reach, independent of the top-bar selection |
| Configuration inheritance | Per-setting chain: value at platform, organization, company and store, who changed it and when, which level is in effect, default |
| Configuration administration UI | Category tabs, details drawer, set/change, "use inherited value", change history, conflict handling |
| Audit configuration changes | History from `audit_logs`; `audit.configuration_changes_enabled` now controls auditing of non-sensitive settings (sensitive settings always audited) |
| Module enablement | Organization → Modules and features: switch plan modules on/off, feature switches (multiple companies, branches, warehouses) enforced by the backend |

Additionally: store receipt profile (header, footer, pharmacist and registration number), company
profile (registered address, contact, invoice terms), personal preferences on My profile.

## Architecture decisions

| Decision | Rationale |
|---|---|
| `ModuleAccess` reads module/feature state from the database on every check | consistent with the no-cache authorization model; switching applies on the next request |
| Settings of disabled modules are hidden and rejected (`MODULE_DISABLED`) | the module's permissions already disappear in the authorization query; settings follow the same rule |
| Administration views take an explicit level (`scope`, `scopeId`) validated by `BusinessContextResolver` | an administrator can configure store X while "All stores" is selected; ids from another tenant give 403 |
| History reads existing `audit_logs` rows | no second history table; history and audit cannot diverge |
| `expectedVersion` with `-1` for "no override" | a newly created override has version 0, so "none" needs its own value; omitted = last write wins (backwards compatible) |
| New `MODULE_MANAGE` permission | module switching without granting `SUBSCRIPTION_MANAGE` (plan changes, Phase 10) |
| Feature checks in the services (company, store, onboarding) | the UI hides actions, the backend refuses them; bulk onboarding cannot bypass `MULTI_COMPANY` |

## Database changes

**V10** `organization_features` (composite FK to the organization, unique per organization and
feature), `MODULE_MANAGE` permission granted to OWNER and ORG_ADMIN, updated description of
`audit.configuration_changes_enabled`.

## API contracts (new or changed, under `/api/v1`)

| Endpoint | Guard |
|---|---|
| `GET configurations/view?scope=&scopeId=` | CONFIG_VIEW at the level; platform admin for PLATFORM |
| `GET configurations/keys/{key}/chain?scope=&scopeId=` | CONFIG_VIEW at the level |
| `GET configurations/history?scope=&scopeId=[&key=&page=&size=]` | CONFIG_VIEW at the level |
| `PUT configurations/{scope}/{scopeId}/{key}` gains `expectedVersion`; `DELETE` gains `?expectedVersion=` | unchanged (setting's permission at the level) |
| `GET organizations/{id}/modules` (adds `description`, `inPlan`) | member |
| `PUT organizations/{id}/modules/{code}` `{enabled}` | MODULE_MANAGE |
| `GET organizations/{id}/features`, `PUT organizations/{id}/features/{code}` `{enabled}` | member / MODULE_MANAGE |
| `GET/PUT stores/{id}/settings` | STORE_VIEW / STORE_MANAGE |
| `GET/PUT companies/{id}/settings` | COMPANY_VIEW / COMPANY_MANAGE |

New error codes: `CONFIG_CONFLICT` (409), `MODULE_DISABLED`, `MODULE_CORE`, `MODULE_NOT_AVAILABLE`
(400), `MODULE_NOT_IN_PLAN` (403), `FEATURE_DISABLED` (400).

## Frontend screens

* **Settings**: "Configure" picker (organization, companies, stores), category tabs, source chip
  ("Set here", "From organization", "Default"), details drawer with inheritance chain and history,
  edit dialog sending `expectedVersion` with a clear conflict message, "Use inherited value".
  A level without `CONFIG_VIEW` shows a permission message.
* **Platform settings** (`/platform/settings`, navigation entry for platform administrators only).
* **Organization → Modules and features**: switches with reasons when locked (core, planned, not in
  plan, no permission); confirmation before turning something off.
* **My profile → Preferences**: time zone, date and number format for the user only.
* **Store → Receipt** tab; **Company → Registered address and invoice terms** card.
* Feature-aware actions: add/activate branch or warehouse, warehouse mode switch, "Add company",
  "+ New company" in onboarding are hidden when the feature is off, with a notice.

## Test results (actually executed)

**Backend: `./gradlew clean build`: BUILD SUCCESSFUL, 96 tests, 0 failures, 0 skipped** (Phase 2: 79)

| Suite (new in Phase 3) | Tests | Covers |
|---|---|---|
| `ConfigurationAdminIT` | 4 | explicit store view without context headers; chain levels, winner, updatedBy; history per level and per key; remove override; expectedVersion conflicts for set and delete; other tenant 403; store manager views/edits store but not organization; billing operator 403; platform view only for platform admins; USER level rejected; audit switch off/on (sensitive switch always audited) |
| `ModuleEnablementIT` | 4 | disabling PHARMACY hides and blocks its settings and chain; re-enable; audit once per real change; core/planned/unknown modules rejected; module outside the plan can be turned off but not on (403); a permission of a disabled module disappears on the next request and returns when re-enabled; MODULE_MANAGE required (ORG_ADMIN yes, company manager no); other tenant blocked |
| `FeatureFlagIT` | 4 | MULTI_COMPANY off blocks a second company and new companies in bulk onboarding (stores for the existing company still work); BRANCHES off blocks create and reactivate, keeps existing; WAREHOUSES off blocks warehouse stores and new warehouses, keeps the default; a feature of a disabled module is off and cannot be enabled |
| `ProfileSettingsIT` | 2 | store receipt profile: read, update, stale version 409, audit, operator read-only, other tenant 403; company profile: update, PIN validation, other tenant 403 |
| `ConfigVersionCheckTest` | 3 | expectedVersion semantics |

All Phase 1 and Phase 2 suites pass unchanged.

**Frontend**
* `tsc -b` and `npm run build`: no type errors, production bundle built.
* `npm test` (Vitest + RTL): 10 files, 27 tests passed (Phase 2: 18). New: level picker
  (tree order, no organization level for store staff, default from the top-bar selection),
  `ConfigAdmin` (source chip, chain with "In effect", history line, `expectedVersion` sent,
  conflict message, 403 message), `ModulesCard` (lock reasons, enabled/disabled switches,
  read-only without MODULE_MANAGE).
* `npx playwright test` (Chromium, new JAR on port 8081 + production bundle on 4173, because the
  developer's own servers occupied 8080/5173): **3/3 passed** on two consecutive runs. The very
  first run timed out at the registration step of two specs on a cold JVM (as in Phases 1 and 2).
  New `configuration.spec.ts`: organization prefix → store override from "All stores" → chain
  shows the store in effect and history lists both changes → "Use inherited value" restores the
  organization value → Warehouses turned off → the store's warehouse tab shows the notice and no
  "Add warehouse".

**Operations**: the new JAR started against the existing `finsure_dev` database and Flyway applied
V10 on top of Phase 2 data (upgrade path verified); `/actuator/health` = UP.

## Known issues and limitations

1. **Level picker lists reachable levels, not permitted ones.** It shows the organization (with
   organization-wide access), fully accessible companies and reachable stores; if the user lacks
   `CONFIG_VIEW` there, the page explains it instead of hiding the level (avoids one permission
   request per level).
2. **Platform administrators without an organization**: the Platform settings page works, but the
   dashboard and other organization pages have nothing to show; a platform console is part of the
   super admin phase.
3. **History** shows changes since auditing exists; changes made while the audit switch was off
   are (by design) not listed for non-sensitive settings.
4. **Turning off Multiple companies** does not deactivate existing additional companies; it only
   prevents new or reactivated ones.
5. Email delivery still logs only (unchanged); Linux deployment and the Windows service remain
   unverified (unchanged).

## Next phase

Phase 4 (spec §20): pharmacy master data (products, categories, manufacturers, customers,
suppliers, units, GST configuration, barcodes, store-level overrides), or the super admin phase if
it is brought forward.

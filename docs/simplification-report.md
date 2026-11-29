# Simplification Report

**Date:** 2026-11-29. **State:** implemented and verified, not committed.

Before the pharmacy modules are built, the foundation was reduced to what an early-stage pharmacy
business needs. The goal was fewer concepts, not fewer safeguards. Tenant isolation, central
authorization, the configuration engine, auditing and the platform console are unchanged in
behaviour.

## Resulting model

```
Platform → Tenant (subscription and billing account)
            └── Organization (the business; exactly one per tenant)
                 ├── Legal identity: legal name, PAN, business type, registered address, invoice terms
                 ├── GST registrations: one GSTIN per state, all under the organization's PAN, one primary
                 ├── Modules: Platform (core), Pharmacy, Accounting
                 └── Stores (each uses the GSTIN of its state; the store is the stock location)
```

| Area | Levels |
|---|---|
| Access (roles) | Organization or one store |
| Configuration | Platform → Organization → Store → User preference |
| Context headers | `X-Organization-Id`, `X-Store-Id` |
| Plan limits | stores, users, storage |

Built-in roles: Owner, Administrator, Accountant (organization level); Store manager, Billing
operator (store level). Roles are read-only (`GET /api/v1/roles`).

## What was removed, and why

| Removed | Why | Replacement |
|---|---|---|
| **Company** level | It mostly carried legal and GST data. A second legal entity is better served by a second tenant (separate books, subscription and GST returns). | Legal name, PAN, business type, invoice terms and GST registrations moved onto the organization. |
| **Several organizations per tenant** | Tenant and organization were two names for the same customer. | `organizations.tenant_id` is unique. A person can still belong to several businesses (each a tenant); the organization switcher appears only then. "New organization" is gone. |
| **Branches** | Not needed by a single-counter or multi-store pharmacy; a branch with its own stock is a store. | Add a store. |
| **Warehouses** | Stock location per store is enough to start. | The store is the stock location. A warehouse model can be added with the inventory phase if a customer needs it. |
| **Hospital / laboratory** placeholders | Empty packages and a planned module made every rule more complex. | Modules stay pluggable (`module_definitions`, `organization_modules`); a future module is a new package and migration. |
| **Custom roles** (role editor, permission matrix, clone, deactivate) | Five built-in roles cover the early customers; custom roles bring escalation rules and UI that need support. | Built-in roles, extended by migration when a module needs a new role. |
| **Feature switches** (`MULTI_COMPANY`, `BRANCHES`, `WAREHOUSES`) | They guarded the removed features. | A behaviour that must vary per business becomes a configuration key. |
| Company/organization plan limits, `HOSPITAL_PHARMACY` store type, `ROLE_*`, `COMPANY_*`, `BRANCH_*`, `WAREHOUSE_*`, `SUBSCRIPTION_MANAGE` permissions, `organization_settings`, `company_settings`, `tenant_settings` | Belonged to the removed features or were unused. | Profile data lives on the organization record and `store_settings`. |

Kept as decided: several GSTINs (one per state), personal preferences, modules, the super admin
console with manual payments and read-only mode after the subscription ends.

## Database

The Flyway migrations were rewritten as a clean baseline V1–V7 (platform, identity and security,
business, configuration, system, Spring Session, seed). The old V1–V11 are gone, so existing
databases must be recreated. `finsure_dev` was reset (public schema dropped and recreated) and
the new baseline applied on start-up. Earlier dev tenants are gone; the e2e platform
administrator is recreated by the bootstrap variables. No plan is seeded, so a platform
administrator creates the first plan.

New database rules:

* `UNIQUE (tenant_id)` on organizations: one business per tenant.
* `organization_gst_registrations`: GSTIN unique; one active registration per state; one primary.
* A store's registration must belong to its organization (composite FK); `StoreService` also
  requires that its state matches the store's state. Without an explicit choice the store uses
  the registration of its state, otherwise the primary one, otherwise none.
* All GSTINs share the organization's PAN (`OrganizationService`: the first GSTIN sets an empty
  PAN; later GSTINs and PAN changes must match).

## Fix made along the way

With custom roles gone, Administrator holds the same permissions as Owner, so the old "the target
has permissions you lack" check no longer protected a second owner from an administrator. There is
now an explicit rule: only an owner can manage a member who holds the Owner role (covered by
`MemberAdminIT.ownerSelfAndHigherPrivilegedMembersAreProtected`).

## Tests

| Suite | Before | After | Result |
|---|---|---|---|
| Backend (`./gradlew clean build`, PostgreSQL `finsure_test`) | 111 | 95 | all pass |
| Frontend unit (Vitest) | 38 | 40 | all pass; `tsc` and `npm run build` clean |
| Playwright (JAR on 8081, preview on 4173, fresh `finsure_dev`) | 4 | 4 | all pass |

Removed suites: `BranchWarehouseIT`, `FeatureFlagIT`, `RoleManagementIT`, `RoleGrantPolicyTest`
(custom-role scope rules) and the permission-matrix test. New or rewritten coverage:

* GST registrations: PAN match, one per state, a GSTIN is registered only once, make primary.
* Stores: the GSTIN of the store's state, refused registrations of another state or organization.
* One organization per tenant (database constraint).
* `GET /roles` lists the five built-in roles; roles are assignable only at their level.
* Accountant sees all stores but cannot create stores; a store manager sees only their store.
* Organization legal details and invoice terms.
* Frontend: context selector (All stores or one store), configuration levels, GST registrations
  card (validation, server errors, read-only).
* e2e: multi-store onboarding, configuration inheritance, and adding a GSTIN that a new store in
  that state picks up.

## Known issues and notes

* Changing a store's state does not re-pick its GSTIN automatically when a registration was chosen
  explicitly; the save is refused (`STATE_GSTIN_MISMATCH`) until the registration is changed or
  set to Automatic.
* `number_sequences` still allows the `GST_REGISTRATION` scope for invoice series
  (`billing.invoice_sequence_scope`); it is only used once invoicing exists.
* The phase reports in `docs/phase-*.md` describe the earlier model and are kept as history.

## Further candidates to postpone (not removed)

These exist in the schema but have no feature yet. They cost little and were left in place, but
could be dropped the same way if you prefer an even smaller base:

* `import_jobs`, `export_jobs` and `attachments` (no import/export or upload screens yet).
* The Accounting module flag (no accounting screens yet).

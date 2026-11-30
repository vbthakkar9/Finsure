# Simplification Summary

**Date:** 2026-11-29. **State:** implemented and verified, not committed.
The full write-up, including known issues, is in [simplification-report.md](simplification-report.md).

The structure is now **Platform → Tenant → Organization → Store**, with exactly one organization
per tenant.

## What changed

- **Removed:** companies, more than one organization per tenant, branches, warehouses, hospital,
  custom roles and feature switches. Backend, frontend, API and docs no longer mention them, apart
  from the old phase reports, which are kept as history.
- **Organization:** it now holds what the company used to: legal name, PAN, business type,
  registered address and invoice terms. It keeps several GSTINs, one per state, all under the
  organization's PAN, with one marked primary. There is a new "GST registrations" card on the
  Organization page.
- **Stores:** each store uses the GSTIN registered for its state. A GSTIN from another state or
  another business is refused.
- **Roles:** five fixed roles. Owner, Administrator and Accountant cover the whole organization;
  Store manager and Billing operator cover one store. The Roles and Companies pages are gone.
- **Plans:** limits are now stores, users and storage only.
- **Database:** the migrations were rewritten from scratch as seven new files (V1–V7).

## Bug found and fixed

Administrator now has the same permissions as Owner, so the old check no longer stopped an
administrator from suspending a second owner. An explicit rule was added: only an owner can manage
another owner. A test covers it.

## Test results

| Suite | Before | Now | Result |
|---|---|---|---|
| Backend | 111 | 95 | all pass |
| Frontend unit | 38 | 40 | all pass; type check and production build clean |
| End-to-end | 4 | 4 | all pass, on a freshly reset `finsure_dev` |

The backend has fewer tests because the suites for removed features went with them. New tests
cover GSTIN rules (PAN match, one per state), store GSTIN checks, one organization per tenant, the
read-only roles list and the GST registrations card.

## Before starting the backend (bootRun)

- `finsure_dev` was reset, since the old database can't take the new migrations. All earlier dev
  tenants are gone.
- Start the backend with `FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL` and
  `FINSURE_BOOTSTRAP_PLATFORM_ADMIN_PASSWORD` set so a platform admin gets created.
- No plan is seeded, so create one under Plans before creating a tenant.

## Further candidates to postpone (left in place)

- The import/export job and attachment tables, which have no screens yet.
- The Accounting module switch, which has nothing behind it yet.

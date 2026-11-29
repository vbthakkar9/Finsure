# Report: Platform Administration (super admin)

Date: 2026-11-29 · Plan: [phase-saas-admin-plan.md](phase-saas-admin-plan.md) · Environment: Windows 10,
OpenJDK 21.0.2, PostgreSQL 18, Node 26.13, Gradle 8.14.3 (wrapper)

## Business requirements covered

| Requirement | Delivered |
|---|---|
| Tenants created by platform administrators (no trial, no sign-up) | `POST /platform/tenants` creates tenant, period (+ optional payment), owner, organization, company and first store; public `/auth/register` and the register page are removed; trials are retired |
| Owner account setup | new owners are PENDING and receive a set-password link (`/set-password`); existing accounts are linked and notified |
| Read-only after the subscription ends | write permissions vanish without a period in force; 402 `SUBSCRIPTION_ENDED`; banner "read-only until renewed"; dashboard shows the ended plan |
| Manual renewals and payments | renew / change plan (new period), record payments (append-only), cancel, per-tenant limit overrides |
| Plans | create, edit, deactivate, delete when never used; limits, price, billing period, modules |
| Renewal reminders | daily job, thresholds from `subscription.reminder_days`, one-off per threshold, "ended" notice |
| Tenant management | list with search and filters (status, subscription state, ending within), detail with usage, periods, payments, organizations and owners; rename, suspend, reactivate, resend set-password link |
| Platform users | search, detail (memberships, sessions), lock/unlock, password reset link, sign out everywhere, grant/revoke platform administration |
| Audit | platform-wide activity log and sign-in log with filters |
| Platform dashboard | tenants by status, subscription states, ending within 7/30 days, totals, payments this month and per month (6 months), ending-soon list |

## Architecture decisions

| Decision | Rationale |
|---|---|
| Read-only rule inside the central permission query (`p.is_read_only OR period in force`) | one place; the UI hides write actions automatically through effective permissions; no per-endpoint changes |
| Denied write permission in an inactive tenant throws 402 `SUBSCRIPTION_ENDED` | users see why a change is refused instead of a generic 403 |
| `USER_SESSION_REVOKE` counts as read-only | ending sessions is a security action that must stay possible |
| No separate write interceptor | all tenant write endpoints were verified to check a write permission (controller or service) |
| Subscription history as periods in `tenant_subscriptions`; overlap check under the tenant row lock | renewals can be recorded in advance; V1's "one active row per tenant" index is dropped |
| `/api/v1/platform/**` restricted in `SecurityConfig` plus `PlatformGuard` in every service | defence in depth; platform administrators still have no permissions inside tenants |
| Pending owner accounts with single-use setup tokens (hash stored) | no passwords chosen by administrators; same token pattern as invitations and resets |
| Reminder job de-duplicated in `subscription_reminders`; scheduling can be disabled per node | safe re-runs and multi-node deployments |
| A plan change disables modules outside the new plan immediately | modules are entitlements of the plan; data is kept |

## Database changes

**V11**: `subscription_payments` (append-only trigger), `subscription_reminders`,
`account_setup_tokens`, `permissions.is_read_only`, `tenant_subscriptions.notes`, dropped
`uq_tenant_subscriptions_current`, `security.account_setup_ttl_hours`, `subscription.reminder_days`,
templates `OWNER_WELCOME`, `OWNER_ADDED`, `SUBSCRIPTION_EXPIRING`, `SUBSCRIPTION_ENDED`, login event
`ACCOUNT_SETUP_COMPLETED`, `is_default_trial` cleared.

## API contracts

Public: `POST /auth/account-setup/preview`, `POST /auth/account-setup/complete` (removed:
`POST /auth/register`). Member: `GET /me/subscription`.

Platform administrators (`/api/v1/platform`): `GET/POST tenants`, `GET/PUT tenants/{id}`,
`POST tenants/{id}/suspend|reactivate`, `POST tenants/{id}/owners/{userId}/setup-link`,
`POST tenants/{id}/subscriptions`, `POST tenants/{id}/subscriptions/{periodId}/payments`,
`PUT tenants/{id}/limits`, `POST tenants/{id}/subscriptions/cancel`, `GET/POST plans`,
`GET/PUT/DELETE plans/{id}`, `GET modules`, `GET users`, `GET users/{id}`,
`POST users/{id}/lock|unlock|password-reset`, `POST/DELETE users/{id}/platform-admin`,
`GET audit`, `GET logins`, `GET dashboard`.

## Frontend screens

Platform console (`/platform`, own layout and navigation, for platform administrators only):
dashboard (stat tiles, payments-per-month bar chart, ending-soon list), tenants (filters, new
tenant dialog), tenant detail (subscription, usage, organizations and owners, periods, payments;
renew/change plan, record payment, edit limits, cancel, suspend, rename), plans (editor with module
checkboxes), users and user detail, audit (activity / sign-ins), platform settings. Tenant app:
subscription banner (ending soon / read-only), dashboard card for ended subscriptions, account menu
entry "Platform console". Auth: `/set-password`; the login page explains that accounts are created
by the administrator. A platform administrator without an organization lands in the console.

## Test results (actually executed)

**Backend: `./gradlew clean build`: BUILD SUCCESSFUL, 111 tests, 0 failures** (Phase 3: 96)

| Suite | Tests | Covers |
|---|---|---|
| `PlatformTenantIT` (new) | 5 | tenant creation with new owner (PENDING, cannot sign in, preview, weak password, set password, single-use link, owns org/company/store, audit, list search); resend link invalidates the old one; suspend blocks and signs out, reactivate, rename; every platform endpoint 403 for owners and 401 anonymous; invalid period, inactive plan, locked existing account |
| `SubscriptionLifecycleIT` (new) | 4 | ended period: reads work, write permissions gone, 402 for branch/config/store/invitation, profile still works, banner and dashboard state ENDED, renewal restores writes; cancel → read-only; overlap rejected, follow-up period, payments recorded, negative amount rejected, payments immutable, other tenant's period 404; limit override enforced; plan change disables ACCOUNTING with audit |
| `PlatformAdministrationIT` (new) | 4 | plan create/duplicate code/unknown module/update/stale version/in-use delete refused/delete; user search, detail, lock (sessions ended, login refused), unlock, reset link, grant/revoke admin, self-revoke refused, audit rows; reminders once per threshold, again at 1 day, once when ended, not for a tenant renewed in advance; audit and sign-in filters, dashboard figures |
| `CommonAuthorizationServiceTest` | +1 | denied write permission in a read-only tenant → `SUBSCRIPTION_ENDED` |
| `AuthenticationIT` | +1 (2 rewritten) | `/auth/register` gone; account setup sets the HttpOnly session cookie; **simultaneous sign-ins of one account all succeed** (bug found by the parallel e2e run, fixed) |
| `StoreAndOnboardingIT` | rewritten 1 | an existing owner account is linked to a second tenant |

All other suites unchanged and passing; the test helper `registerOwner` now creates tenants
through the platform API and the set-password link.

**Frontend**
* `tsc -b` and `npm run build`: no type errors, bundle built.
* `npm test`: 12 files, 38 tests passed (Phase 3: 27). New: set-password page (validation, sign-in,
  invalid link), subscription banner states, create-tenant form validation and payment payload,
  plan module locking, console guard (non-admins sent away, admins see the console).
* `npx playwright test` (new JAR on 8081 with a bootstrap platform administrator, bundle on 4173):
  **4/4 passed** on two consecutive runs. The first run after starting the JVM timed out in two
  specs (as in earlier phases). New `platform-admin.spec.ts`: admin signs in and lands in the
  console → creates a tenant in the dialog → owner sets a password from the logged link →
  admin cancels → owner sees the read-only banner and no "Add store" → admin renews with a
  payment → owner can add stores again. The three earlier specs now create their tenants
  through the platform API.

Defects found and fixed during testing: the renew dialog's plan was empty when the plans loaded
after the form (and after a cancellation); simultaneous sign-ins of one account failed with 409
(`last_login_at` was written through the versioned entity).

**Operations**: the JAR applied V11 on the existing `finsure_dev` data (Phase 3) and created the
bootstrap platform administrator `e2e-admin@finsure.local` there (development database only).

## Known issues and limitations

1. **No payment gateway** (by decision); payments are recorded by hand.
2. **Email delivery still only logs** (set-password, reminders). Configure a real sender before
   production.
3. Existing development tenants keep their earlier TRIAL period and become read-only when it ends.
4. Plan changes recorded for the future still disable modules outside the new plan immediately.
5. Lists in the console load up to 100 tenants/users (200 audit rows) with a notice when there are
   more; the API supports paging.
6. The overlap rule is enforced in the service under a row lock, not by a database constraint.
7. Linux deployment and the Windows service remain unverified (unchanged).

## Next phase

Phase 4 (spec §20): pharmacy master data.

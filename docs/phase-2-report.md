# Phase 2 Report: SaaS and Organization (spec §20)

Date: 2026-11-29 · Plan: [phase-2-plan.md](phase-2-plan.md) · Environment: Windows 10, OpenJDK 21.0.2,
PostgreSQL 18, Node 26.13, Gradle 8.14.3 (wrapper)

## Business requirements covered

| Spec item | Delivered |
|---|---|
| Tenant registration, organization creation, owner onboarding, company and store management | Phase 1 (unchanged). Onboarding now offers an optional "Invite your team" step |
| Optional branches | Edit, deactivate, reactivate (code uniqueness per store) |
| Optional warehouses | Edit, deactivate, reactivate, change the default warehouse. The default cannot be deactivated |
| User management | Invitations by email (create, list, resend, cancel, public preview/accept), member list with filters, member detail, suspend, reactivate, remove, active sessions with "sign out everywhere", profile and password self-service |
| Role management | Custom roles per organization: create, edit, clone (system or custom), deactivate/activate, delete when never used. System roles read-only |
| Permission management | Permission catalogue with grantable level, permission matrix editor, scope rule and no-escalation guard |
| Store assignments | Assign and revoke roles at organization, company or store scope; `me/context` and access follow on the next request |

Super admin (platform administration) is **not** part of Phase 2 and remains planned as a
separate phase (see the plan, §10).

## Architecture decisions

| Decision | Rationale |
|---|---|
| `RoleGrantPolicy` holds all granting rules (scope rule, no escalation, OWNER only by owners, protected members) | one place, unit-tested, no duplicated checks in controllers |
| `permissions.scope_level` column (narrowest grantable role level) | makes "which permission fits which role" data, not code; the UI matrix mirrors it |
| User administration is organization-level (`USER_*`, `ROLE_*` are ORGANIZATION-scoped) | members and roles belong to the organization; V9 removed the ineffective `USER_VIEW` grant from company/store system roles |
| Invitations do not create users up front; the account is created (or linked) on acceptance | no half-created PENDING accounts; pending invitations still count as seats |
| Existing accounts accept by confirming their current password | proves control of the account without requiring a prior sign-in; session starts after commit |
| Seats = members (active, suspended, invited) + pending unexpired invitations, tenant row locked | concurrent invitations cannot exceed the plan; suspension does not free a seat (removal does) |
| Suspension/removal revoke sessions only when no active membership remains | a person working for two organizations keeps their session for the other one |
| Tokens in request bodies (`POST /invitations/preview`, `/accept`), stored as SHA-256 | tokens stay out of access logs and are useless if the table leaks |
| Store detail page gates actions with the store's own permissions (`X-Store-Id` override) | a store manager working from "All stores" still sees the actions they are allowed to use |

## Database changes

* **V8** `organization_invitations` (composite FK to the organization, unique token hash, one
  PENDING invitation per organization and email, scope check).
* **V9** `permissions.scope_level` and its values; `USER_VIEW` removed from `COMPANY_MANAGER` and
  `STORE_MANAGER`; `security.invitation_ttl_hours` (default 72, PLATFORM/ORGANIZATION);
  `INVITATION` email template; `PASSWORD_CHANGED` login audit event.

## API contracts (new, under `/api/v1`)

| Area | Endpoints | Guard |
|---|---|---|
| Members | `GET users` (status, q, roleId, storeId, page, size), `GET users/{id}`, `GET users/{id}/roles` | USER_VIEW |
| | `POST users/{id}/suspend`, `POST users/{id}/reactivate`, `DELETE users/{id}` | USER_MANAGE + member protection |
| | `POST users/{id}/roles`, `DELETE users/{id}/roles/{scopeType}/{assignmentId}` | USER_MANAGE + RoleGrantPolicy |
| Invitations | `GET/POST invitations`, `POST invitations/{id}/resend`, `DELETE invitations/{id}` | USER_MANAGE + RoleGrantPolicy |
| | `POST invitations/preview`, `POST invitations/accept` | public (token) |
| Roles | `GET permissions`, `GET roles`, `GET roles/{id}` | ROLE_VIEW |
| | `POST roles`, `PUT roles/{id}`, `POST roles/{id}/clone`, `POST roles/{id}/deactivate`, `POST roles/{id}/activate`, `DELETE roles/{id}` | ROLE_MANAGE + RoleGrantPolicy |
| Branches | `PUT stores/{id}/branches/{branchId}`, `POST …/deactivate`, `POST …/activate` | BRANCH_MANAGE (store) |
| Warehouses | `PUT stores/{id}/warehouses/{whId}`, `POST …/deactivate`, `POST …/activate`, `POST …/make-default` | WAREHOUSE_MANAGE (store) |
| Me | `PUT me/profile`, `POST me/change-password` | authenticated |

Organization, company and store ids are always taken from the validated context
(`BusinessContextResolver`) or re-checked against it; ids from another organization return 403
(scopes) or 404 (members, roles, invitations).

## Frontend screens

* **Users**: members table (search, status filter, role chips, last sign-in) and invitations tab
  (status, expiry, resend, cancel); invite dialog with scope → company/store → role selection.
* **User detail**: profile, status actions with confirmations, role assignments per level with
  add/remove, active sessions with "sign out everywhere".
* **Roles**: list (system/custom, level, permission and member counts); create dialog and role
  page with a permission matrix grouped by category. Permissions not grantable at the role level
  are hidden; permissions the user does not hold are disabled with an explanation. Clone,
  deactivate/activate, delete.
* **Accept invitation** (public): preview, new-account form or existing-account password,
  signs in on success; clear message for invalid or expired links.
* **My profile**: details, change password, own sessions with per-session sign-out.
* **Store detail**: edit/deactivate/activate branches and warehouses, make default warehouse.
* Navigation: Users (USER_VIEW), Roles (ROLE_VIEW); "My profile" in the account menu.

## Test results (actually executed)

**Backend: `./gradlew test`: BUILD SUCCESSFUL, 79 tests, 0 failures, 0 skipped** (Phase 1: 55)

| Suite (new in Phase 2) | Tests | Covers |
|---|---|---|
| `InvitationIT` | 5 | new user accepts a store invitation and sees only that store; token stored hashed and single use; existing user accepts with password and joins a second organization; duplicates, existing members, scope mismatch, expiry, resend (new token), cancel; plan user limit incl. pending invitations; USER_MANAGE required, OWNER escalation blocked, other tenant's store and invitations rejected, forged organization header |
| `MemberAdminIT` | 7 | suspension blocks the next request and reactivation restores it (session kept when another membership exists); suspending the last membership ends sessions; removal deletes roles, hides the member, requires a new invitation; owner, self and higher-privileged members protected; store assignment/revocation changes `me/context` and access immediately; company role covers only its company's stores; cross-tenant members and scopes rejected |
| `RoleManagementIT` | 4 | catalogue scope levels; custom role assigned by invitation; permission removed from the role → 403 on the next request without re-login; deactivated role grants nothing; assigned role cannot be deleted; scope rule, unknown permissions, reserved system codes, system roles read-only, clone, delete; admin cannot grant SUBSCRIPTION_MANAGE or clone OWNER; store manager has no role access; roles isolated per organization |
| `BranchWarehouseIT` | 2 | branch edit, code clash, deactivate/activate; default warehouse rules, make default, edit; other tenant blocked |
| `ProfileIT` | 2 | profile update; change password (wrong current, policy, other sessions ended, current kept, new password works) |
| `RoleGrantPolicyTest` | 4 | scope rule unit tests |

All Phase 1 suites pass unchanged (AuthenticationIT 13, AuthorizationIT 7, StoreAndOnboardingIT 10,
ConfigurationIT 4, unit tests 21).

**Frontend**
* `npx tsc` and `npm run build`: no type errors, production bundle built.
* `npm test` (Vitest + RTL): 7 files, 18 tests passed (Phase 1: 11). New: accept-invitation page
  (validation, new account sign-in, existing account password, invalid link) and permission matrix
  (scope filtering, disabled not-held permissions, toggling, scope rule parity with the backend).
* `npx playwright test` (Chromium, running JAR + production bundle): **2/2 passed**.
  New `team-invitation.spec.ts`: owner adds a second store → invites a billing operator to the
  main store → the operator accepts in a separate browser and sets a password → sees only the main
  store and no Users menu → the owner suspends them → the operator's next page load ends at sign in.
  The first run timed out on a cold JVM (as in Phase 1) and exposed a real bug: the members list
  was served from a 30-second cache, so a newly accepted member did not appear. Members and
  invitations now always refetch when opened.

**Operations**: the new JAR started against the existing `finsure_dev` database and Flyway applied
V8 and V9 on top of Phase 1 data (upgrade path verified); `/actuator/health` = UP.

## Known issues and limitations

1. **Email delivery** still uses `LoggingNotificationSender`: invitation links appear only in the
   server log. A real SMTP sender is required before production use. (Open decision 1 in the plan:
   the link is not returned to the inviter in the API, also not in `dev`.)
2. **Separate permissions** for inviting and suspending were not introduced; both use
   `USER_MANAGE` (open decision 2, default kept).
3. **Warehouse mode switch**: the plan said turning off warehouse mode should be blocked while
   active warehouses exist. The Phase 1 behaviour was kept instead: turning it off deactivates the
   store's warehouses (history kept) and the store becomes the stock location again. This is
   covered by the existing Phase 1 tests and avoids breaking them.
4. The members list loads up to 100 members per request with client-side search; the API supports
   paging (`page`, `size`) for larger organizations, the UI shows a notice when more exist.
5. A member with no roles stays a member (no store access). Removing their last role does not
   remove the membership.
6. Linux deployment and the Windows service setup remain unverified (unchanged from Phase 1).

## Next phase

Phase 3 (spec §20): configuration engine extensions (module enablement UI and remaining scopes),
or the super admin phase if it is brought forward.

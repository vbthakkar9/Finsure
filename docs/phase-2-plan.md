# Phase 2 Plan: SaaS and Organization (spec §20)

Status: **implemented** (see `docs/phase-2-report.md`) · Prepared: 2026-11-28 · Baseline: commit `73ec798` (Phase 1)

This plan follows the per-phase structure from spec §21. When Phase 2 is finished, the results go into
`docs/phase-2-report.md`, which has the same sections plus test results.

## 1. Goal and scope

The goal is to let an owner run their organization without help from a developer. That means
inviting staff, defining roles, assigning people to companies and stores, and suspending or
removing them. Every change takes effect on the next request, because permissions are always read
from the database.

| Spec item | Status | Phase 2 work |
|---|---|---|
| Tenant registration | Done in Phase 1 | Owner self-registration creates the tenant and a trial subscription. No change |
| Organization creation | Done in Phase 1 | `POST organizations`, limited by the plan. No change |
| Owner onboarding | Done in Phase 1 | Wizard plus `POST onboarding/stores`. Add an optional "invite your team" step |
| Company management | Done in Phase 1 | Companies and GST registrations. No change |
| Store management | Done in Phase 1 | Store create and edit. Guard the warehouse-mode toggle (see §2.7) |
| Optional branches | **Extend** | Create exists. Add edit and deactivate |
| Optional warehouses | **Extend** | Create exists. Add edit and deactivate |
| User management | **New** | Invitations, member list and detail, suspend, reactivate, remove, profile self-service |
| Role management | **New** | Custom roles for each organization, cloning system roles, deactivation |
| Permission management | **New** | Permission catalogue API, permission matrix editor, privilege-escalation guard |
| Store assignments | **New** | Assign and unassign users and roles at organization, company and store scope |

### Out of scope

* **Super admin (platform administration).** Deferred: see §10.
* **SMTP email delivery.** Messages still go through the `NotificationSender` interface, and the
  default sender only logs them. A real SMTP sender is a separate task.
* **CSRF protection, session fixation protection and rate limiting.** The spec excludes all
  three (§7, §9).
* **Pharmacy modules.** These are Phases 4–8.

## 2. Business requirements

### 2.1 Invitations
* An inviter who holds `USER_MANAGE` invites someone by email into the current organization. The
  invitation carries one initial role and its scope:
  * **ORGANIZATION**: an organization-level role.
  * **COMPANY**: a company-level role plus the company ID.
  * **STORE**: a store-level role plus the store ID.

  The role's `scope_level` must match the chosen scope.
* If the email already belongs to a user, the invitation links that existing account. Otherwise a
  user is created with status `PENDING` and no usable password.
* The invitation token is sent through `NotificationSender` using a new `INVITATION` template.
  Only a SHA-256 hash of the token is stored, and the token can be used once.
* Invitations expire after the `security.invitation_ttl_hours` setting (new, default 72). Expired
  invitations can be resent, which issues a new token and invalidates the old one, or cancelled.
* There can be only one pending invitation per organization and email address.
* The plan's user limit (`subscription_plans.max_users`, or the tenant override) is checked when
  the invitation is created. The check locks the tenant row, as in Phase 1, so two parallel
  invitations can't both pass.

### 2.2 Accepting an invitation
* Public page `/accept-invitation?token=…`. It first shows a preview: organization name, the
  inviter and the role.
* **New user:** sets their name and a password, which must satisfy `PasswordPolicy`. The user
  becomes `ACTIVE`, and the membership and role assignment are created.
* **Existing user:** must be logged in as the invited email address. Accepting adds the membership
  and the role.
* A token that is expired, cancelled or already used is rejected. All three cases return the
  same error.

### 2.3 Member administration
* **Member list:** filter by status, role, company or store, and search by name or email.
* **Member detail:** profile, memberships, role assignments grouped by scope, and active sessions.
  Each session can be revoked through the existing `SessionAdminController`.
* **Suspend, reactivate and remove** (sets `organization_members.status` to `SUSPENDED`, back to
  `ACTIVE`, or to `REMOVED`):
  * Access is lost on the very next request, because the authorization query already requires an
    active membership.
  * If the user has no other active membership anywhere, all of their sessions are revoked
    (`SessionService.revokeAll`).
  * The organization owner (`is_owner`) can't be suspended or removed, and the last active `OWNER`
    role assignment can't be revoked.
  * Removing a member also marks their company and store memberships in this organization as
    `REMOVED` and deletes their role assignments. The audit log keeps the history.

### 2.4 Role and store assignments
* Assign or revoke a role at organization, company or store scope for an existing member.
* Assigning a store role creates or reactivates the matching `store_members` row. Assigning a
  company role does the same for `company_members`. This reuses the methods in
  `RoleAssignmentService`.
* The selector (`me/context`) and dashboard of the affected user reflect the change on their next
  request.

### 2.5 Custom roles
* Each organization can create, edit, deactivate and reactivate its own roles. A role has a code,
  name, description, scope level and a set of permissions.
* **Clone:** copy a system role into an editable organization role.
* System roles (`is_system = true`) are read-only.
* **Scope rule:** a role can only contain permissions whose `scope_level` is valid at the role's
  level:
  * A STORE role can only hold STORE-scoped permissions.
  * An ORGANIZATION role can hold organization-, company- and store-scoped permissions.
* A role that is still assigned to someone can only be deactivated, not deleted. A deactivated
  role grants nothing; the authorization query already filters on `roles.status`.
* The permission catalogue shows only permissions whose module is core or enabled for the
  organization (`organization_modules`).

### 2.6 Privilege-escalation guard
* Creating, editing or assigning a role must not grant any permission the actor doesn't currently
  hold at that scope. The check uses `CommonAuthorizationService.effectivePermissions`, which reads
  the database with no cache.
* Only an `OWNER` can assign the `OWNER` role.
* Actors can't change their own role assignments (prevents self-escalation and self-lockout).

### 2.7 Branches and warehouses
* Branches and warehouses can be edited (name, code, address) and deactivated or reactivated.
  Both tables already have a `status` column.
* Turning off `stores.warehouse_enabled` is rejected while the store has active warehouses. When
  warehouse mode is off, the store itself remains the stock location (spec §11).

### 2.8 Profile self-service
* `PUT me/profile` updates name and mobile number.
* `POST me/change-password` requires the current password, applies `PasswordPolicy`, and revokes
  the user's other sessions while keeping the current one.

## 3. Architecture decisions

| Decision | Rationale |
|---|---|
| New `invitation` feature package (entity, repository, service, controller, DTOs, mapper) | follows the feature-package layout from §14 and keeps the `user` package small |
| Invitation tokens follow the `PasswordResetService` pattern: random 32 bytes, URL-safe, only the SHA-256 hash stored, single use | proven in Phase 1. A database leak doesn't expose usable tokens |
| `RoleGrantPolicy` (in `authorization`) is the single place for the escalation and scope checks | avoids repeating checks in controllers (§8). Easy to unit-test |
| Every endpoint uses `@PreAuthorize("@commonAuthorizationService…")`. Organization, company and store IDs come from `BusinessContextResolver` / `AuthorizedContext`, never from the request body | spec §8: never trust client IDs. Path IDs are re-checked to belong to the authorized organization |
| No permission caching is introduced. Suspension, removal and role edits take effect on the next request | spec §8 |
| Every membership, role, permission and invitation change writes to `audit_logs` (category SECURITY) with before/after JSON | spec audit requirements; `AuditService` already exists |
| Session revocation reuses `SessionService.revokeAll` / `revoke` | one session lifecycle implementation |
| Platform-admin bypass stays only inside `CommonAuthorizationService`. Member and role APIs are scoped to an organization | keeps the deferred super-admin work (§10) unblocked |

## 4. Database changes (Flyway)

**V8__invitations.sql**
* `organization_invitations` table:
  * Columns: `id`, `tenant_id`, `organization_id`, `email`, `token_hash` (unique), `role_id`,
    `scope_type` (ORGANIZATION / COMPANY / STORE), `scope_id` (null for organization scope),
    `status` (PENDING / ACCEPTED / CANCELLED / EXPIRED), `expires_at`, `invited_by`,
    `accepted_user_id`, `accepted_at`, audit columns and `version`.
  * Composite foreign key `(organization_id, tenant_id)` → `organizations`.
  * Partial unique index on `(organization_id, lower(email)) WHERE status = 'PENDING'`.
  * Indexes on `(tenant_id)` and `(organization_id, status)`.

**V9__role_management.sql**
* `roles`: unique `(organization_id, code)` for organization roles.
* New config definition: `security.invitation_ttl_hours` (INTEGER, PLATFORM/ORGANIZATION, default
  72, range 1–720).
* New notification template: `INVITATION` (EMAIL).
* Permissions: keep the existing `USER_MANAGE` and `ROLE_MANAGE`. Decide during implementation
  whether separate `USER_INVITE` and `MEMBER_SUSPEND` permissions are needed. If they are, seed
  them here and grant them to OWNER and ORG_ADMIN.

The membership tables already have the status values that are needed:
* `organization_members.status` includes `INVITED`, `SUSPENDED` and `REMOVED`.
* `company_members.status` and `store_members.status` include `SUSPENDED` and `REMOVED`.
* `users.status` includes `PENDING`.

No other schema changes are expected. `docs/database.md` (ER diagram) will be updated.

## 5. API contracts (`/api/v1`)

All responses use the Phase 1 envelope.

| Method and path | Guard | Purpose |
|---|---|---|
| `GET users` | USER_VIEW | Member list (filters, paging) |
| `GET users/{userId}` | USER_VIEW | Member detail with assignments |
| `POST users/{userId}/suspend` · `POST users/{userId}/reactivate` | USER_MANAGE | Membership status |
| `DELETE users/{userId}` | USER_MANAGE | Remove from organization |
| `GET users/{userId}/roles` | USER_VIEW | Assignments grouped by scope |
| `POST users/{userId}/roles` · `DELETE users/{userId}/roles/{assignmentId}` | USER_MANAGE + RoleGrantPolicy | Assign or revoke at org, company or store scope |
| `GET invitations` · `POST invitations` | USER_MANAGE | List and create |
| `POST invitations/{id}/resend` · `DELETE invitations/{id}` | USER_MANAGE | Resend and cancel |
| `GET invitations/preview?token=` · `POST invitations/accept` | public (added to `PUBLIC_PATHS`) | Preview and accept |
| `GET permissions` | ROLE_VIEW | Catalogue grouped by module and scope, module-gated |
| `GET roles` · `GET roles/{id}` | ROLE_VIEW | System and organization roles |
| `POST roles` · `PUT roles/{id}` · `POST roles/{id}/clone` | ROLE_MANAGE + RoleGrantPolicy | Custom roles |
| `POST roles/{id}/deactivate` · `POST roles/{id}/activate` | ROLE_MANAGE | Role status |
| `PUT stores/{id}/branches/{branchId}` · `POST …/deactivate` · `POST …/activate` | BRANCH_MANAGE (store scope) | Branch maintenance |
| `PUT stores/{id}/warehouses/{warehouseId}` · `POST …/deactivate` · `POST …/activate` | WAREHOUSE_MANAGE (store scope) | Warehouse maintenance |
| `PUT me/profile` · `POST me/change-password` | authenticated | Self-service |

Swagger/OpenAPI annotations are added to every new controller.

## 6. Frontend screens

* **Users:** a DataTable with filters, an invite dialog (email, scope, company or store picker, and
  a role list filtered by scope), and a pending-invitations tab with resend and cancel.
* **User detail:** profile, role assignments per scope with add and revoke, suspend, reactivate
  and remove (each behind a ConfirmDialog), and active sessions with revoke.
* **Roles:** a list with system and custom badges. The role editor has a permission matrix grouped
  by module and filtered by scope level, plus clone, deactivate and activate.
* **Accept invitation:** a public page under `AuthLayout` that handles both new and existing users.
* **Profile:** edit profile and change password, opened from the user menu.
* **Store detail:** edit, deactivate and activate for branches and warehouses.
* **Onboarding:** an optional final step, "Invite your team", which can be skipped.
* Navigation items and buttons are shown according to `usePermissions` (`me/permissions`). The
  backend still enforces every check. No non-functional buttons.

## 7. Test plan

**Backend integration tests** (local PostgreSQL `finsure_test`, existing `AbstractIntegrationTest` helpers)
* `InvitationIT`:
  * invite and accept for a new user and for an existing user;
  * expired, cancelled and reused tokens are rejected;
  * a duplicate pending invitation is rejected;
  * the user plan limit is enforced;
  * the role scope must match;
  * a store invitation only grants that store.
* `MemberAdminIT`:
  * suspension → the next request gets 403, and reactivation restores access;
  * removal deletes role assignments;
  * removing someone's last membership revokes their sessions;
  * the owner and the last OWNER are protected;
  * users can't change their own role assignments.
* `RoleManagementIT`:
  * create, edit and clone custom roles;
  * system roles are immutable;
  * permissions outside the role's scope are rejected;
  * escalation attempts are rejected;
  * removing a permission from a role → 403 on the next request without logging in again;
  * a deactivated role grants nothing.
* `StoreAssignmentIT`:
  * assigning or unassigning a store changes `me/context` and access;
  * company-scope assignment covers the company's stores only.
* `BranchWarehouseIT`:
  * edit, deactivate and activate branches and warehouses;
  * warehouse mode can't be turned off while active warehouses exist.
* **Cross-tenant check:** every new endpoint is called with a second tenant's IDs and must return 403.

**Backend unit tests:** `RoleGrantPolicyTest` and `InvitationTokenTest`.

**Frontend**
* Vitest + RTL: invite dialog validation, permission matrix scope filtering, accept-invitation page
  for a new and an existing user.
* Playwright e2e: owner invites a billing operator to store A → the operator accepts and sets a
  password → the operator sees only store A → the owner suspends the operator → the operator's next
  request redirects to login.

Regression: all 55 Phase 1 backend tests, 11 Vitest tests and the existing e2e test must still pass.

## 8. Implementation order

1. Migrations V8–V9 and the entities and repositories.
2. Invitation backend (service, controller, template, public paths).
3. Member administration (suspend, reactivate, remove, session revocation).
4. Roles, permission catalogue and `RoleGrantPolicy`.
5. Role and store assignment endpoints.
6. Branch and warehouse maintenance, plus the warehouse-mode guard.
7. Profile self-service.
8. Backend tests (§7), with `./gradlew clean build` passing.
9. Frontend screens and tests, with `npm test`, `npm run build` and `npm run e2e` passing.
10. Documentation: `security.md` (invitations, escalation guard), `database.md`, `architecture.md`,
    README, and `docs/phase-2-report.md`.

## 9. Acceptance criteria, open decisions and risks

**Acceptance criteria**
* Every row marked New or Extend in §1 works end to end through the UI and is covered by tests.
* `./gradlew clean build`, `npm test`, `npm run build` and `npm run e2e` all pass, with no
  Phase 1 regressions.
* No permission caching, and no organization, company or store IDs trusted from request bodies.

**Open decisions**
1. **Invitation links in development.** Email is only logged, so the invitation link appears in the
   server log. Should the `dev` profile also return the link in the invite response, so it can be
   copied in the UI? The default is no: the link stays in the log only.
2. **Separate permissions.** Should `USER_INVITE` and `MEMBER_SUSPEND` be split out of
   `USER_MANAGE`? The default is to keep `USER_MANAGE`.

**Risks**
* Any new endpoint that forgets to check organization ownership of a path ID breaks tenant
  isolation. This is mitigated by the cross-tenant test on every endpoint (§7).
* The escalation logic is subtle (scope matching, OWNER handling). It is mitigated by putting it
  in one place (`RoleGrantPolicy`) with dedicated unit tests.

## 10. Deferred: Super admin (platform administration)

Super admin functionality is **required**, but it is **not part of Phase 2**. It will be planned as
its own phase: spec Phase 10, "SaaS Administration", or earlier if it is brought forward.

**Already in place (Phase 1)**
* `users.is_platform_admin`, plus `PlatformAdminBootstrap`, which creates the first admin from
  `FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL` / `_PASSWORD`.
* `CommonAuthorizationService.isPlatformAdmin`, checked against the database on every request.
* What a platform admin can do today:
  * edit PLATFORM-scope configuration;
  * revoke any user's sessions;
  * access actuator endpoints beyond `health`.
* `/auth/me` returns `platformAdmin`.

**To be built**
* Platform admin console: a separate layout and routes, visible only to platform admins.
* Tenant management:
  * list, search and detail;
  * suspend and reactivate, where suspension blocks every member through the existing
    active-tenant check.
* Subscription plans: create and edit plans and their modules, change a tenant's plan,
  per-tenant limit overrides, and trial expiry and renewal handling.
* Per-tenant and per-organization module enablement (`organization_modules`).
* Platform dashboard: tenants, users, stores, plan usage and trials expiring soon.
* Platform-wide audit log and login audit viewer.
* Platform-wide user lookup (support tasks: unlock an account, revoke sessions).
* Managing platform administrators: grant and revoke `is_platform_admin`, with full audit.

**Constraints Phase 2 must respect**
* Member and role APIs stay scoped to an organization.
* The platform-admin bypass lives only in `CommonAuthorizationService`.
* Super-admin endpoints will use a separate `/api/v1/platform/**` namespace.

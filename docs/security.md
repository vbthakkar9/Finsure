# Security Design

## Authentication: custom servlet filter + server-side sessions

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant SR as SessionRepositoryFilter (Spring Session JDBC)
    participant F as SessionAuthenticationFilter
    participant DB as PostgreSQL
    participant C as Controller (+ @PreAuthorize)
    B->>SR: request + Cookie FINSURE_SESSION
    SR->>DB: load SPRING_SESSION by id (expired → none)
    SR->>F: request with HttpSession (or none)
    alt no session / no FINSURE_USER_ID
        F-->>B: 401 UNAUTHENTICATED (protected path)
    else session found
        F->>DB: SELECT email, status FROM users WHERE id = ?
        alt user missing or not ACTIVE
            F->>F: invalidate session
            F-->>B: 401 ACCOUNT_INACTIVE
        else active
            F->>F: SecurityContext ← FinsurePrincipal(userId, email, sessionId)
            F->>C: continue
            C->>DB: CommonAuthorizationService permission query
            C-->>B: response
            F->>F: finally: SecurityContextHolder.clearContext()
        end
    end
```

* **Session store**: `spring_session` / `spring_session_attributes` (Flyway V6). The cleanup job
  removes expired sessions every 5 minutes.
* **Stored attributes** (identity only): `FINSURE_USER_ID`, principal-name index, login time,
  client IP, user agent. Permissions and business context are **never** stored in a session.
  `AuthenticationIT.sessionStoresIdentityOnlyNoPermissions` checks this.
* **Cookie**: `FINSURE_SESSION`, `HttpOnly`, `SameSite=Lax`, `Path=/`, `Secure` when
  `FINSURE_COOKIE_SECURE=true` (default in the `prod` profile).
* **Timeout**: idle timeout from configuration key `security.session_timeout_minutes` (platform scope).
* **Concurrent sessions**: `security.max_concurrent_sessions`. On login, the oldest sessions beyond
  the limit are deleted and logged as `SESSION_EVICTED`.
* **Logout**: invalidates the session (`POST /api/v1/auth/logout`).
* **Revocation**: users can list and end their own sessions (`/api/v1/auth/sessions`). Holders of
  `USER_SESSION_REVOKE` can end sessions of their organization's members, and platform admins can
  end any user's sessions (`/api/v1/admin/users/{userId}/sessions`). Sessions are addressed by a
  SHA-256 *handle* so raw session ids (bearer credentials) are never exposed.
* **Passwords**: BCrypt (strength 12, configurable), policy from `security.password_*` keys.
  Unknown emails are checked against a dummy hash to keep timing similar.
* **Password reset**: 256-bit random token, only its SHA-256 hash is stored, single use, expires
  per `security.password_reset_token_minutes`. A reset ends all sessions of the user. The
  forgot-password response never reveals whether an account exists.
* **Login audit**: `login_audit_logs` records success, failure, logout, eviction, revocation and resets.

### Public endpoints
`/api/v1/auth/login`, `/forgot-password`, `/reset-password`, `/account-setup/preview`,
`/account-setup/complete`, `/api/v1/invitations/preview`, `/api/v1/invitations/accept`,
`/actuator/health`, `/actuator/info`, and the OpenAPI docs (disabled by default in `prod`).
Everything else requires a session. Other `/actuator/**` endpoints and `/api/v1/platform/**`
require a platform administrator. There is no public self-registration.

### Platform administration (super admin)

* **Access**: `/api/v1/platform/**` is restricted in `SecurityConfig` to platform administrators
  (`users.is_platform_admin`, read from the database per request) and every platform service
  re-checks it (`PlatformGuard`). Platform administrators get no permissions inside tenants.
* **Tenant creation**: tenant, first subscription period, owner account, organization (with an
  optional first GSTIN) and first store in one transaction. A new owner is created PENDING (cannot sign in) and receives a
  set-password link (`account_setup_tokens`: 256-bit token, SHA-256 stored, single use, expires
  per `security.account_setup_ttl_hours`). An existing account is linked and notified.
* **Suspension** (`tenants.status = SUSPENDED`) blocks all members on the next request (the
  authorization queries require an ACTIVE tenant); members without another membership are signed
  out. **Locking** a user (`LOCKED`) ends all sessions and refuses sign-in.
* **Platform administrators** can grant or revoke platform administration; nobody can revoke or
  lock themselves, and the last active platform administrator cannot be removed or locked.
* Every console action is audited (SECURITY); payments are append-only (database trigger).

### Read-only mode (ended subscription)

A tenant without a subscription period in force (ended, cancelled or not started) keeps only
permissions marked `is_read_only` (the `*_VIEW` permissions and `USER_SESSION_REVOKE`). The rule is
part of the central permission query, so the UI hides write actions through the effective
permissions, and a refused write returns 402 `SUBSCRIPTION_ENDED` instead of 403. Personal actions
(profile, password, own preferences and sessions, notifications) keep working. All tenant write
endpoints are guarded by a write permission (checked when this rule was introduced).

## Authorization model

| Concept | Table | Notes |
|---|---|---|
| Permission | `permissions` | code + `module_code`; `scope_level` (ORGANIZATION or STORE) and `is_read_only` |
| Role | `roles` | built-in only, read-only (`GET /roles`); `scope_level` ORGANIZATION or STORE |
| Role grants | `role_permissions` | fixed by the seed migration |
| Organization role | `user_roles` | applies to the organization and every store |
| Store role | `user_store_roles` + `store_members` | applies to that store only |

Built-in roles:

| Role | Level | Permissions |
|---|---|---|
| `OWNER` | organization | everything; the only role that can grant or revoke OWNER |
| `ORG_ADMIN` (Administrator) | organization | everything except granting OWNER or managing owners |
| `ACCOUNTANT` | organization | read access to the organization and all stores (view permissions) |
| `STORE_MANAGER` | store | view and manage the store and its settings, dashboard; view products, customers and suppliers, set store prices, manage customers |
| `BILLING_OPERATOR` | store | view the store, dashboard; view products and customers, add and edit customers |

Pharmacy permissions (module PHARMACY, V8): `PRODUCT_VIEW`, `CUSTOMER_VIEW`, `SUPPLIER_VIEW`
(store level, read-only), `PRODUCT_PRICE_MANAGE`, `CUSTOMER_MANAGE` (store level),
`PRODUCT_MANAGE`, `SUPPLIER_MANAGE` (organization level). Owner and Administrator hold all of them;
Accountant holds the three VIEW permissions. Turning the Pharmacy module off removes all of them;
after the subscription ends only the VIEW permissions remain. Store prices are changed through
`PUT /products/{id}/store-settings/{storeId}`, which requires `PRODUCT_PRICE_MANAGE` at that store.
Master data ids from another organization are answered with 404.

Custom roles were removed in the simplification. New roles are added by migration when a module
needs them.

Effective permissions at a store = permissions of (organization roles ∪ store roles), restricted
to modules enabled for the organization and, after the subscription ends, to read-only
permissions. Every check is one SQL query (see `AuthorizationRepository`). Nothing is cached.

### Granting rules (`RoleGrantPolicy`)

All invitation, assignment and member changes go through one component:

| Rule | Enforcement |
|---|---|
| **Level rule** | A role is assignable only at its own level: organization roles to the organization, store roles to one store (`ROLE_SCOPE_MISMATCH`). |
| **No escalation** | Inviting with a role, assigning or revoking a role: the actor must currently hold every permission of the role at the target level (fresh DB query). Only holders of the OWNER role may grant or revoke OWNER. |
| **Protected members** | Nobody changes their own membership or roles. The organization owner (`organization_members.is_owner`) cannot be suspended, removed or re-roled by others. A member holding OWNER can only be managed by another owner. A member whose organization-role permissions exceed the actor's cannot be managed by that actor. |

Membership suspension and role revocation take effect on the affected user's next request,
because every check reads the current tables. When a user is left without any active membership
(and is not a platform administrator), their sessions are revoked as well.

### Invitations

* `POST /invitations` (USER_MANAGE) stores a SHA-256 hash of a 256-bit random token, single use,
  valid for `security.invitation_ttl_hours` (default 72, organization-overridable). One pending
  invitation per organization and email. Pending invitations count against the plan's user limit
  (tenant row locked during the check).
* The token is sent with the `INVITATION` email template through the email outbox (see "Email" below).
* `POST /invitations/preview` and `POST /invitations/accept` are public; the token is the
  credential and is sent in the request body, not the URL path. Unknown, used, cancelled and
  expired tokens all return the same `INVALID_INVITATION` error.
* New email: the account is created with the chosen password (password policy applies).
  Existing account: the person confirms with their current password, and the organization is
  added to that account. A suspended membership cannot be re-activated through an invitation.
* Acceptance creates the membership and the role in one transaction, then starts a session.

### Self-service

`PUT /me/profile` (name, mobile) and `POST /me/change-password` (requires the current password,
applies the policy, ends the user's other sessions and keeps the current one; recorded as
`PASSWORD_CHANGED` in `login_audit_logs`).

### Modules and configuration

* **Module enablement** (`PUT /organizations/{id}/modules/{code}`) requires `MODULE_MANAGE` in that
  organization (granted to OWNER and ORG_ADMIN). A module can only be enabled when it is available
  and included in the tenant's current plan; core modules cannot be switched. The authorization
  query already ignores permissions of modules that are not enabled, so disabling a module removes
  its permissions on the next request (no cache). Its settings are hidden and cannot be written
  (`MODULE_DISABLED`).
* **Configuration administration** (`/configurations/view`, `/keys/{key}/chain`, `/history`) checks
  `CONFIG_VIEW` at the explicitly requested organization or store via
  `BusinessContextResolver` (ids from another tenant give 403); PLATFORM requires a platform
  administrator; personal preferences are never part of these views. Writes still check the
  setting's `required_permission` at the target level. `expectedVersion` (-1 = no override
  existed) turns concurrent changes into 409 `CONFIG_CONFLICT`.
* **Audit**: sensitive settings are always audited. Other settings are audited while
  `audit.configuration_changes_enabled` resolves to true for the changed level; switching it is
  itself sensitive and always recorded. Module changes are always audited.

## Explicit exclusions (initial release, by requirement)

| Excluded | How it is ensured |
|---|---|
| CSRF protection / tokens | `http.csrf(disable)`; `AuthenticationIT.stateChangingRequestsDoNotRequireCsrfToken` |
| Session fixation protection | `sessionFixation().none()`; login does not rotate the session id |
| JWT / refresh tokens | no JWT dependency; identity comes only from the server-side session |
| Rate limiting | no rate-limit filter or dependency (no Bucket4j/Redis) |

These can be added later in `SecurityConfig` and `AuthService` without changing the rest of the
design. Because there is no CSRF protection, keep `SameSite=Lax` (the default) and same-origin
deployment until CSRF protection is introduced.

## Email

* Every email (password setup, password reset, invitation, renewal reminder) is written to
  `email_outbox` in the caller's transaction and delivered after commit by `EmailDispatcher`, so a
  rolled-back operation sends nothing and a mail outage cannot break or slow a request.
* Production (`prod` profile) uses SMTP with STARTTLS and logs only the recipient. The `log`
  transport, which writes whole emails including their secret links to the log, is the default
  only outside the prod profile and warns at startup.
* Outbox rows contain the links, so they are deleted after `finsure.mail.retention-days` (30) and
  the platform API never returns the body. Resend, cancel and test emails are audited.

## Other protections in place

* Input validation with Bean Validation on every request DTO, plus database CHECK constraints
  (GSTIN, PAN, PIN code, state codes, enums).
* SQL injection: JPA/JDBC with bind parameters only. Dynamic SQL fragments are built from constants.
* XSS: React escapes output; the API returns JSON only; no HTML rendering of user content.
* Error responses never contain stack traces. The `X-Request-Id` correlates logs.
* Secrets only through environment variables; nothing sensitive in the repository.
* Audit: `audit_logs` is append-only (an UPDATE/DELETE trigger raises an error). It records data
  changes, configuration changes (before/after), and authorization and context denials.
* HTTPS: terminate TLS at Nginx and set `FINSURE_COOKIE_SECURE=true` (see deployment guides).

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
`/api/v1/auth/login`, `/register`, `/forgot-password`, `/reset-password`, `/actuator/health`,
`/actuator/info`, and the OpenAPI docs (disabled by default in `prod`). Everything else requires a
session. Other `/actuator/**` endpoints require a platform administrator.

## Authorization model

| Concept | Table | Notes |
|---|---|---|
| Permission | `permissions` | code + `module_code` (module-specific permissions for pharmacy, hospital ...) |
| Role | `roles` | system templates (`tenant_id` NULL) or organization-specific; `scope_level` ORGANIZATION / COMPANY / STORE |
| Role grants | `role_permissions` | |
| Organization role | `user_roles` | applies to every company/store of the organization |
| Company role | `user_company_roles` + `company_members` | applies to the company and its stores |
| Store role | `user_store_roles` + `store_members` | applies to that store only |

System roles: `OWNER`, `ORG_ADMIN` (organization); `COMPANY_MANAGER`, `ACCOUNTANT` (company);
`STORE_MANAGER`, `BILLING_OPERATOR` (store). Phase 2 adds custom roles per organization.

Effective permissions at a store = permissions of (organization roles ∪ company roles for the
store's company ∪ store roles), restricted to modules enabled for the organization. Every check is
one SQL query (see `AuthorizationRepository`). Nothing is cached.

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

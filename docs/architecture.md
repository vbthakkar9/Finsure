# Finsure Architecture

Finsure is a multi-tenant healthcare ERP delivered as a **feature-based modular monolith**:
one Spring Boot application, one PostgreSQL database and one React SPA. Pharmacy is the first
product module. Hospital (HMS) modules plug into the same platform later.

## 1. System architecture

```mermaid
flowchart LR
    subgraph Client
        B[Browser<br/>React + TypeScript SPA]
    end
    subgraph Server["Linux or Windows server (no containers)"]
        N[Nginx<br/>static SPA + reverse proxy<br/>TLS termination]
        subgraph App["finsure.jar (Spring Boot 3, Java 21)"]
            RF[RequestIdFilter]
            SR[Spring Session<br/>repository filter]
            AF[SessionAuthenticationFilter<br/>custom servlet filter]
            MS[Method security<br/>@PreAuthorize]
            CA[CommonAuthorizationService]
            CTRL[REST controllers /api/v1]
            SVC[Feature services]
            RF --> SR --> AF --> MS --> CTRL --> SVC
            MS -.-> CA
            SVC -.-> CA
        end
        PG[(PostgreSQL<br/>business data<br/>+ SPRING_SESSION)]
        FS[(Log files<br/>backups)]
    end
    B -- HTTPS, session cookie --> N
    N -- /api/* --> App
    N -- /* --> B
    App --> PG
    App --> FS
    S3[(S3-compatible storage<br/>optional, future)] -.-> App
```

* **Same-origin deployment**: Nginx serves the SPA and proxies `/api` to the JAR, so the HTTP-only
  session cookie works without CORS. Cross-origin is possible with `FINSURE_CORS_ALLOWED_ORIGINS`.
* **Stateless application nodes**: sessions live in PostgreSQL (Spring Session JDBC), so more JAR
  instances can be added behind Nginx later without sticky sessions.
* **Optional infrastructure** (Redis, S3, JasperReports) is not required. Nothing in the
  foundation depends on it.

## 2. Module structure and dependencies

```mermaid
flowchart TB
    subgraph Platform["Common platform"]
        common[common<br/>API envelope, errors, base entities]
        security[security<br/>filter, session, principal, auth]
        authorization[authorization<br/>CommonAuthorizationService,<br/>BusinessContextResolver]
        audit[audit]
        configuration[configuration<br/>engine + number sequences]
        tenant[tenant] --- subscription[subscription]
        organization[organization] --- company[company] --- store[store]
        store --- branch[branch] & warehouse[warehouse]
        user[user / me] --- role[role]
        notification[notification]
        onboarding[onboarding]
        dashboard[dashboard]
    end
    subgraph Pharmacy["pharmacy (Phase 4+)"]
        product & sales & purchase & inventory & gst & accounting
    end
    subgraph Hospital["hospital (future, empty)"]
        hms[patients, OPD, IPD, ...]
    end
    integration[[integration ports<br/>future]]

    Pharmacy --> authorization & configuration & audit & store & company
    Hospital --> authorization & configuration & audit & organization
    Pharmacy -. only via .-> integration
    Hospital -. only via .-> integration
    onboarding --> organization & company & store & subscription & security
    dashboard --> authorization & subscription & organization
    authorization --> audit
    security --> configuration
```

Rules:

1. `common`, `security`, `authorization`, `configuration` and `audit` know nothing about pharmacy or hospital.
2. `pharmacy` and `hospital` never import each other. Integration goes through interfaces in a
   future `com.finsure.integration` package (see `hms-integration.md`).
3. Each feature package owns its controller / service / repository / entity / dto / mapper.
   Entities are never returned from the API. MapStruct maps them to DTOs.
4. Cross-feature writes use the owning feature's service (e.g. onboarding calls
   `StoreService.createInternal`). There are no repository calls across features.

### Backend package layout (`com.finsure`)

| Package | Responsibility |
|---|---|
| `common` | `ApiResponse`/`ApiError` envelope, `GlobalExceptionHandler`, `AuditableEntity`, request id, GSTIN/PAN validation |
| `config` | `FinsureProperties`, JPA auditing, OpenAPI |
| `security.filter` | `SessionAuthenticationFilter` (custom `OncePerRequestFilter`) |
| `security.session` | session creation, concurrent-session limits, listing and revocation |
| `security.principal` | `FinsurePrincipal`, `FinsureAuthentication`, `SecurityUtils` |
| `security.authentication` | login/logout/me/session, forgot/reset password, password policy, login audit |
| `authorization` | `CommonAuthorizationService`, `BusinessContextResolver`, `AuthorizationRepository` (SQL), `RoleGrantPolicy` (scope rule, escalation and member-protection guards) |
| `member` | organization members: list, detail, suspend/reactivate/remove, role assignments (Phase 2) |
| `invitation` | invitations by email with an initial role; public preview/accept (Phase 2) |
| `tenant`, `subscription` | SaaS tenants, subscription periods (current period, read-only state), plan limits, module entitlements, renewal reminders (scheduled daily) |
| `organization`, `company`, `store`, `branch`, `warehouse` | business hierarchy; `ModuleService` (module enablement within the plan, feature switches) and `ModuleAccess` (enablement checks used by authorization-adjacent services); store receipt profile and company profile settings |
| `role`, `user` | custom roles and permission catalogue, role assignments, current-user context tree/permissions, profile self-service, platform admin bootstrap |
| `configuration` | definitions, scoped values, inheritance resolver, validation, number sequences; administration views per level, inheritance chain, change history, optimistic conflict check (Phase 3) |
| `onboarding` | multi-store onboarding of an existing organization |
| `platform` | platform console (super admin): tenants, subscription periods and payments, plans, users and platform administrators, audit, dashboard (`/api/v1/platform/**`) |
| `dashboard` | owner dashboard |
| `notification` | in-app notifications, templates, outbound sender abstraction |
| `audit` | append-only audit trail |
| `pharmacy`, `hospital` | reserved module roots |

## 3. Tenant and organization isolation

```
SaaS platform
└── Tenant (customer account, subscription)
    └── Organization (owner's business group)          ← organization_members, user_roles
        ├── Company (legal entity / PAN)                ← company_members, user_company_roles
        │   ├── GST registrations (GSTIN per state)
        │   └── Store (point of sale)                   ← store_members, user_store_roles
        │       ├── Branches (optional)
        │       └── Warehouses (optional)
        └── Settings, modules, subscription usage
```

* Every tenant-owned row carries `tenant_id`, and rows below an organization carry their parent ids.
  **Composite foreign keys** such as `(company_id, organization_id) → companies(id, organization_id)`
  make cross-tenant or cross-organization links impossible at the database level.
* Users are global identities. A user can be a member of several organizations, even in different
  tenants, with different roles per organization, company and store.
* Clients *request* a context with `X-Organization-Id`, `X-Company-Id` and `X-Store-Id`.
  `BusinessContextResolver` validates every id against memberships in the database and produces an
  `AuthorizedContext`. Services take tenant/org/company/store ids only from that object.
* If the user belongs to exactly one organization, the header may be omitted.
* Unknown ids and inaccessible ids get the same `403 CONTEXT_ACCESS_DENIED`, so other tenants'
  data cannot be probed. Denials are written to `audit_logs` (category `SECURITY`).

## 4. Authentication (custom servlet filter, server-side sessions)

See [security.md](security.md) for the full flow. In short: Spring Session JDBC resolves the
`FINSURE_SESSION` cookie to a PostgreSQL-stored session. `SessionAuthenticationFilter` reads only
the user id from it, checks the user is ACTIVE in the database, puts a `FinsurePrincipal` (no
authorities) into the `SecurityContext`, rejects protected requests with 401, and clears the
context afterwards. There is no JWT and there are no refresh tokens.

## 5. Centralized authorization

`CommonAuthorizationService` is the only authorization component. Every check runs one SQL query
that evaluates, at that moment:

* active user → active membership → active organization → active tenant
* organization roles ∪ roles on the store's company ∪ roles on the store (each with active membership)
* active roles (system roles or roles of that organization) → `role_permissions` → `permissions`
* the permission's module is core or enabled for the organization (`organization_modules`)

There is no permission cache (no session copy, no request memoization). Revoking a role or
suspending a membership takes effect on the next request (covered by `AuthorizationIT`).

Usage:

```java
@PreAuthorize("@commonAuthorizationService.hasPermission(authentication, 'DASHBOARD_VIEW')")         // header context
@PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_MANAGE')") // path id
authorizationService.require(ctx, "COMPANY_MANAGE");                                                 // in services
```

Also available: `hasAnyPermission`, `hasAllPermissions`, `hasOrganizationAccess`,
`hasCompanyAccess`, `hasStoreAccess`, `hasOrganizationPermission`, `hasCompanyPermission`,
`isPlatformAdmin`, `effectivePermissions`, `accessibleStoreIds`.

## 6. Configuration inheritance

See [configuration.md](configuration.md). Resolution order:
`USER (if user-overridable) → STORE → COMPANY → ORGANIZATION → PLATFORM → definition default`,
limited to the scopes each definition allows. Business behaviour (invoice prefix, negative stock,
FEFO, rounding, password policy ...) is read from the engine, not hard-coded.

## 7. Frontend

React 19 + TypeScript + Vite, MUI 7, React Router 7, TanStack Query, React Hook Form + Zod,
Axios, Recharts, Day.js.

```
src/
  app/            providers, theme, query client
  api/            axios client (cookie auth, context headers, error mapping), endpoint modules
  context/        AuthContext (session via /auth/me), BusinessContext (org/company/store selection)
  routes/         route table, guards
  layouts/        AppLayout (sidebar, top bar, breadcrumbs), AuthLayout
  components/     common, forms, tables, dialogs, layout
  features/       shared feature widgets (store form)
  pages/          auth, dashboard, onboarding, stores, companies, organizations, settings
  hooks/          usePermissions (UI hints only)
  utils/ types/ validations/ test/
```

* No authentication data is stored in browser storage. Only the last selected
  org/company/store and the sidebar collapse state are remembered (`localStorage`, non-sensitive).
* All requests send the selected context headers. React Query keys include the context, so data
  refreshes when the selector changes.
* Navigation shows only modules that exist and that the user may use. Every action is
  re-authorized by the API.

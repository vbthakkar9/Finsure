# Phase 1 Report: Architecture and Foundation (spec §22)

Date: 2026-11-28 · Environment: Windows 10, OpenJDK 21.0.2, PostgreSQL 18, Node 26.13, Gradle 8.14.3 (wrapper)

## Business requirements covered

* Owner self-registration creates the user, tenant, trial subscription, organization (owner
  membership + OWNER role + module entitlements), company (optional GSTIN) and first store in one transaction.
* Login/logout/me/session, forgot/reset password, session listing and revocation (own and administrative).
* Organization profile, additional organizations (plan-limited), module list.
* Companies with multiple GST registrations (GSTIN checksum, PAN consistency, one primary).
* Stores with optional warehouses and branches, auto-generated store codes, GST registration linking.
* Multi-store onboarding (several stores and new companies atomically, plan limits enforced).
* Organization → company → store selector ("All stores", one company, one store) driven by DB-validated access.
* Owner dashboard (structure KPIs, stores by state, subscription usage, recent activity) per selected scope.
* Configuration engine with inheritance, administration API and UI, audit of every change.

## Architecture decisions

| Decision | Rationale |
|---|---|
| Modular monolith, feature packages | spec §5; simple to deploy on one VPS; module boundaries documented in `architecture.md` |
| Spring Session JDBC + custom `OncePerRequestFilter` | server-side sessions in PostgreSQL; the filter is the only authentication source |
| No authorities in the principal; SQL permission check per call | "always check permissions from the database"; immediate revocation |
| Context via request headers, validated by `BusinessContextResolver` | never trust client ids; same response for unknown and foreign ids |
| Composite foreign keys including `tenant_id` / `organization_id` | the database itself prevents cross-tenant references |
| Module-gated permissions (`organization_modules`) | HMS and other modules are enabled by configuration |
| Configuration values as JSONB with typed definitions | one engine for every module; validation and allowed scopes are data |
| Local PostgreSQL for integration tests (no Testcontainers) | Docker is not available. Per the user's decision, tests use `finsure_test` and are rebuilt by Flyway each run |

## Database changes
Flyway V1–V7 (see `database.md`): 41 tables including the two Spring Session tables, reference data seeded in V7.

## API contracts (all under `/api/v1`, Swagger at `/swagger-ui.html`)

| Area | Endpoints |
|---|---|
| Auth | `POST auth/login`, `POST auth/register`, `POST auth/logout`, `GET auth/me`, `GET auth/session`, `POST auth/forgot-password`, `POST auth/reset-password`, `GET auth/sessions`, `DELETE auth/sessions/{handle}` |
| Session admin | `GET/DELETE admin/users/{userId}/sessions`, `DELETE admin/users/{userId}/sessions/{handle}` |
| Me | `GET me/context`, `GET me/permissions`, `GET me/preferences` |
| Organizations | `POST organizations`, `GET/PUT organizations/{id}`, `GET organizations/{id}/modules` |
| Companies | `GET/POST companies`, `GET/PUT companies/{id}`, `GET/POST companies/{id}/gst-registrations` |
| Stores | `GET/POST stores`, `GET/PUT stores/{id}`, `GET/POST stores/{id}/warehouses`, `GET/POST stores/{id}/branches` |
| Onboarding | `GET onboarding/status`, `POST onboarding/stores` |
| Dashboard | `GET dashboard/owner` |
| Configuration | `GET configurations/effective`, `GET configurations/{scope}/{scopeId}`, `PUT/DELETE configurations/{scope}/{scopeId}/{key}` |
| Notifications | `GET notifications`, `POST notifications/{id}/read`, `POST notifications/read-all` |

Responses use the envelope `{ success, data | error{code, message, fieldErrors, requestId}, timestamp }`.

## Frontend screens
Login, Register, Forgot/Reset password, Dashboard, Onboarding wizard, Stores (list, create, detail
with warehouses and branches), Companies (list, create, detail with GST registrations),
Organization (profile, modules, new organization), Settings (effective configuration editor).
Layout: collapsible deep-blue sidebar, top bar with context selector, global search (pages,
companies, stores), notifications, user menu, breadcrumbs, skeletons, empty states, toasts and
confirmation dialogs.

## Test results (actually executed)

**Backend: `./gradlew clean build`: BUILD SUCCESSFUL, 55 tests, 0 failures, 0 skipped**

| Suite | Tests | Covers spec scenarios |
|---|---|---|
| `AuthenticationIT` | 13 | 5, 21, 22; HttpOnly/SameSite cookie, identity-only sessions, concurrent-session eviction, reset flow, no CSRF requirement |
| `AuthorizationIT` | 7 | 1, 2, 3, 4, 5, 6; company-scope roles, forged context headers |
| `StoreAndOnboardingIT` | 10 | 9, 10; bulk onboarding, rollback on failure, plan limits, GSTIN validation, optimistic locking |
| `ConfigurationIT` | 4 | 19, 20; scope rules, validation, audit |
| `CommonAuthorizationServiceTest` | 6 | no-cache DB checks, denial auditing |
| `ConfigurationResolverTest`, `ConfigValueValidatorTest`, `IndianTaxIdsTest`, `PasswordPolicyTest` | 15 | unit logic |

**Frontend**
* `npm test` (Vitest + RTL): 5 files, 11 tests passed (login validation and errors, route guard,
  context selection rules, context selector switching, GSTIN check).
* `npx tsc` and `npm run build`: no type errors, production bundle built.
* `npm run e2e` (Playwright, Chromium, against the running JAR and the production bundle):
  1/1 passed: register → dashboard → onboard 2 stores incl. new company → switch to a single
  store → stores list → sign out → protected route redirects → sign in.

**Operations (Windows, this machine)**
* `java -jar finsure.jar` started against `finsure_dev`; Flyway applied V1–V7; `/actuator/health` = UP;
  unauthenticated API call = 401.
* `deploy/windows/backup.ps1` produced a verified dump. It was restored into a scratch database
  with `pg_restore`, and the data was present.

## Known issues and limitations

1. **Linux execution not verified here.** No Linux host was available. The systemd unit, Nginx
   config and shell scripts are written but not executed. Spec scenario 23 is open.
2. WinSW service installation and Nginx for Windows were not exercised (they need admin rights and
   downloads). The JAR, backup and restore were run directly. Spec scenario 24 is partially verified.
3. Scenarios 7, 8 and 11–18 depend on pharmacy modules (Phases 4–8) and are not applicable yet.
4. User/role management APIs (inviting staff, custom roles) are Phase 2. Tests create staff
   directly in the database.
5. Email delivery uses `LoggingNotificationSender` (logs the message) until an SMTP sender is
   configured. Password-reset links are therefore visible only in server logs in development.
6. Node 25+ exposes an experimental global `localStorage` that shadows jsdom's. `src/test/setup.ts`
   installs an in-memory Storage for tests.
7. Session fixation and CSRF protection are intentionally absent (spec). Keep same-origin
   deployment with `SameSite=Lax` until they are added.
8. Main JS bundle about 320 kB (vendor chunks split). Route-level code splitting can come with later modules.

## Next phase (Phase 2: SaaS and organization)
User invitation and management, custom roles and permission assignment UI, company/store
assignments, organization member administration (suspend, remove, revoke sessions from the UI),
tenant registration controls and branch/warehouse editing.

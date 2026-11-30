# Finsure

Finsure is a multi-tenant healthcare ERP for India. The first product is pharmacy store
management: independent stores and chains, with one GST registration per state under the
business's PAN. Further modules plug into the same platform.

| Layer | Technology |
|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring Security (authorization infrastructure), Spring Session JDBC, Spring Data JPA, Flyway, MapStruct, Springdoc. Built with Gradle (Groovy DSL) |
| Frontend | React 19, TypeScript, Vite, MUI 7, React Router, TanStack Query, React Hook Form + Zod, Axios, Recharts, Day.js |
| Database | PostgreSQL 16+ (developed on 18) |
| Deployment | executable JAR + Nginx on Linux (systemd) or Windows (WinSW service). No Docker |

## Repository

```
backend/    Spring Boot application (com.finsure), Flyway migrations, tests
frontend/   React SPA, Vitest unit tests, Playwright e2e
docs/       architecture, database (ER), security, configuration, phase reports
deploy/     linux/ (systemd, backup), windows/ (WinSW, backup), nginx/, sql/ (database bootstrap)
```

## Local development quick start

Prerequisites: JDK 21, PostgreSQL running on `localhost:5432`, Node.js 20+.

```bash
# 1. Databases (role finsure / password "finsure" for development only)
psql -U postgres -h localhost -f deploy/sql/create-databases.sql

# 2. Backend: http://localhost:8080 (Swagger UI at /swagger-ui.html)
cd backend
./gradlew bootRun                # Windows: .\gradlew.bat bootRun

# 3. Frontend: http://localhost:5173 (proxies /api to :8080)
cd frontend
npm install
npm run dev
```

There is no public sign-up: tenants are created by a platform administrator. Start the backend
once with `FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL` and `FINSURE_BOOTSTRAP_PLATFORM_ADMIN_PASSWORD`
set (it creates the first platform administrator when none exists), sign in at
http://localhost:5173/login, create a plan under **Plans**, then a tenant under **Tenants**. The
owner receives a set-password link (logged by the backend until email delivery is configured).

## Build and test

```bash
cd backend && ./gradlew clean build     # unit + PostgreSQL integration tests (database finsure_test), builds build/libs/finsure.jar
cd frontend && npm test                 # Vitest + React Testing Library
cd frontend && npm run build            # production bundle in frontend/dist
cd frontend && npx playwright install chromium && npm run e2e   # end-to-end (needs the backend running and `npm run build`)
```

Integration tests use a local PostgreSQL database (`finsure_test`, rebuilt by Flyway on each run).
Override the connection with `FINSURE_TEST_DB_URL`, `FINSURE_TEST_DB_USERNAME` and `FINSURE_TEST_DB_PASSWORD`.

## Documentation

* [Architecture](docs/architecture.md): system and module diagrams, tenant isolation, authorization
* [Database](docs/database.md): ER diagrams, constraints, migrations
* [Security](docs/security.md): session filter flow, session lifecycle, RBAC, explicit exclusions
* [Configuration engine](docs/configuration.md): inheritance and keys
* [Phase 1 report](docs/phase-1-report.md): what is implemented, test results, known issues
* [Phase 2 plan](docs/phase-2-plan.md) and [Phase 2 report](docs/phase-2-report.md): users, invitations, roles, permissions, store assignments (super admin deferred)
* [Phase 3 plan](docs/phase-3-plan.md) and [Phase 3 report](docs/phase-3-report.md): configuration administration, inheritance chain and history, module enablement
* [Platform administration plan](docs/phase-saas-admin-plan.md) and [report](docs/phase-saas-admin-report.md): super admin console, tenants created by administrators, subscriptions, payments, read-only mode
* [Phase 4 report](docs/phase-4-report.md): pharmacy master data (products, barcodes, store prices, GST categories, customers, suppliers)
* [Simplification report](docs/simplification-report.md): companies, branches, warehouses, hospital, custom roles and feature switches removed; one organization per tenant (current state)
* Deployment: [Linux](deploy/linux/INSTALL.md) · [Windows](deploy/windows/INSTALL.md)

# Finsure Architecture

Finsure is a multi-tenant healthcare ERP delivered as a **feature-based modular monolith**:
one Spring Boot application, one PostgreSQL database and one React SPA. Pharmacy is the first
product module. Further modules plug into the same platform as new packages that depend only on the
common platform packages.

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
        organization[organization<br/>legal identity, GSTINs, modules] --- store[store]
        user[user / me] --- role[role<br/>built-in, read-only]
        notification[notification]
        onboarding[onboarding]
        dashboard[dashboard]
    end
    subgraph Pharmacy["pharmacy"]
        catalog & product & customer & supplier
        later["inventory, purchase, sales, accounting (Phase 5+)"]
    end

    Pharmacy --> authorization & configuration & audit & store & organization
    onboarding --> organization & store & subscription & security
    dashboard --> authorization & subscription & organization
    authorization --> audit
    security --> configuration
```

Rules:

1. `common`, `security`, `authorization`, `configuration` and `audit` know nothing about product modules.
2. Product modules (pharmacy now) never import each other. A module that needs another goes through an
   interface owned by the platform. Modules are enabled per organization (`organization_modules`).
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
| `authorization` | `CommonAuthorizationService`, `BusinessContextResolver`, `AuthorizationRepository` (SQL), `RoleGrantPolicy` (level rule, owner and member-protection guards) |
| `member` | organization members: list, detail, suspend/reactivate/remove, role assignments (Phase 2) |
| `invitation` | invitations by email with an initial role; public preview/accept (Phase 2) |
| `tenant`, `subscription` | SaaS tenants, subscription periods (current period, read-only state), plan limits, module entitlements, renewal reminders (scheduled daily) |
| `organization`, `store` | business hierarchy: the organization (profile, legal name, PAN, GST registrations, invoice terms) and its stores; `ModuleService` (module enablement within the plan) and `ModuleAccess`; store receipt profile |
| `role`, `user` | built-in roles (read-only `GET /roles`), role assignments, current-user context tree/permissions, profile self-service, platform admin bootstrap |
| `configuration` | definitions, scoped values, inheritance resolver, validation, number sequences; administration views per level, inheritance chain, change history, optimistic conflict check (Phase 3) |
| `onboarding` | multi-store onboarding of an existing organization |
| `platform` | platform console (super admin): tenants, subscription periods and payments, plans, users and platform administrators, audit, dashboard (`/api/v1/platform/**`) |
| `dashboard` | owner dashboard |
| `notification` | in-app notifications, templates, outbound sender abstraction |
| `audit` | append-only audit trail |
| `pharmacy` | Phase 4 master data: `catalog` (units, GST tax categories, product categories, manufacturers, provisioning of defaults), `product` (shared catalogue, barcodes, store-level overrides, history), `customer`, `supplier`; `common` holds shared helpers. All permissions carry module code PHARMACY |

## 3. Tenant and organization isolation

```
SaaS platform
└── Tenant (customer account, subscription)
    └── Organization (the business: legal name, PAN)   ← exactly one per tenant; organization_members, user_roles
        ├── GST registrations (one GSTIN per state, same PAN)
        ├── Store (point of sale, uses the GSTIN of its state) ← store_members, user_store_roles
        └── Settings, modules, subscription usage
```

* Every tenant-owned row carries `tenant_id`, and rows below an organization carry their parent ids.
  **Composite foreign keys** such as `(gst_registration_id, organization_id) → organization_gst_registrations(id, organization_id)`
  make cross-tenant or cross-organization links impossible at the database level.
* `organizations.tenant_id` is unique: one tenant is one business. The tenant is the subscription and
  billing account, the organization is the business.
* Users are global identities. A user can belong to several businesses (each a different tenant),
  with different roles per organization and store.
* Clients *request* a context with `X-Organization-Id` and `X-Store-Id`.
  `BusinessContextResolver` validates every id against memberships in the database and produces an
  `AuthorizedContext`. Services take tenant/org/store ids only from that object.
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
* organization roles ∪ roles on the store (each with active membership)
* active built-in roles → `role_permissions` → `permissions`
* while the subscription has ended, only permissions marked read-only
* the permission's module is core or enabled for the organization (`organization_modules`)

There is no permission cache (no session copy, no request memoization). Revoking a role or
suspending a membership takes effect on the next request (covered by `AuthorizationIT`).

Usage:

```java
@PreAuthorize("@commonAuthorizationService.hasPermission(authentication, 'DASHBOARD_VIEW')")         // header context
@PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_MANAGE')") // path id
authorizationService.require(ctx, "ORG_MANAGE");                                                     // in services
```

Also available: `hasAnyPermission`, `hasAllPermissions`, `hasOrganizationAccess`,
`hasStoreAccess`, `hasOrganizationPermission`, `isPlatformAdmin`, `effectivePermissions`,
`accessibleStoreIds`.

## 6. Configuration inheritance

See [configuration.md](configuration.md). Resolution order:
`USER (if user-overridable) → STORE → ORGANIZATION → PLATFORM → definition default`,
limited to the scopes each definition allows. Business behaviour (invoice prefix, negative stock,
FEFO, rounding, password policy ...) is read from the engine, not hard-coded.

## 7. Frontend

React 19 + TypeScript + Vite, MUI 7, React Router 7, TanStack Query, React Hook Form + Zod,
Axios, Recharts, Day.js.

```
src/
  app/            providers, theme, query client
  api/            axios client (cookie auth, context headers, error mapping), endpoint modules
  context/        AuthContext (session via /auth/me), BusinessContext (organization / store selection)
  routes/         route table, guards
  layouts/        AppLayout (sidebar, top bar, breadcrumbs), AuthLayout
  components/     common, forms, tables, dialogs, layout
  features/       shared feature widgets (store form)
  pages/          auth, dashboard, onboarding, stores, organizations, users, settings, platform
  hooks/          usePermissions (UI hints only)
  utils/ types/ validations/ test/
```

* No authentication data is stored in browser storage. Only the last selected
  organization and store and the sidebar collapse state are remembered (`localStorage`, non-sensitive).
* All requests send the selected context headers. React Query keys include the context, so data
  refreshes when the selector changes.
* Navigation shows only modules that exist and that the user may use. Every action is
  re-authorized by the API.

## Pharmacy master data (Phase 4)

* **Shared catalogue.** Products, categories, manufacturers, units and tax categories belong to the
  organization and are seen by every store. Stores override selling price, stock levels, shelf
  and availability in `store_product_settings`. In a store context (`X-Store-Id`) product
  lists and details carry that store's effective values.
* **Provisioning.** `OrganizationService.createInternal` publishes `OrganizationCreatedEvent`
  inside its transaction. `pharmacy.catalog.PharmacyProvisioning` listens and calls the database
  function `provision_pharmacy_master_data`, which inserts the default units and GST categories.
  The organization package does not depend on pharmacy.
* **History.** Product history is read from `audit_logs` (entity types `product`,
  `product_barcode`, `store_product`); no separate history table.

## Inventory (Phase 5)

* **One writer of stock.** `pharmacy.inventory.stock.StockLedgerService.post(StockPosting)` runs
  in the caller's transaction (MANDATORY). It creates or matches batches, writes
  `stock_movements` and updates batch quantities and `stock_balances`. Purchases (Phase 6) and
  sales (Phase 7) will call it too.
* **Locking.** Balance rows are locked first (ordered by store and product), then the existing
  batches (ordered by id). New batches are created while their balance row is locked. The fixed
  order keeps concurrent postings, including transfers between two stores, free of deadlocks.
  Batch quantities can't go below zero: the service checks it, and a CHECK constraint backs it up.
* **Documents.** `pharmacy.inventory.document.InventoryDocumentService` handles opening stock,
  adjustments, write-offs, counts and transfers: DRAFT → (PENDING_APPROVAL →) POSTED, or
  REJECTED / CANCELLED. The document row is locked (`FOR UPDATE`) and its status checked before
  posting, and `uq_stock_movements_reference` backs this up, so a document posts only once.
* **Approval.** When `inventory.adjustment_requires_approval` is on at the store, adjustments,
  write-offs and counts wait for a holder of `INVENTORY_APPROVE`. The creator may approve only
  when `inventory.allow_self_approval` is on.
* **Valuation.** Each batch keeps its own cost (FIFO value = Σ batch quantity × batch cost). The
  balance keeps a moving weighted-average cost. `inventory.valuation_method` chooses the headline
  figure.
* **Reads.** `pharmacy.inventory.report.InventoryQueryService` (native SQL) serves stock, batches,
  the ledger, expiry buckets, reorder suggestions and valuation. It covers the header store, or
  every accessible store where the user holds the permission. Costs are shown only with
  `INVENTORY_VALUATION_VIEW`.

## Purchase (Phase 6)

* **Package** `com.finsure.pharmacy.purchase`: `order`, `invoice`, `returns`, `payment`, `ledger`, plus
  `PurchaseMath` (line-level GST and rounding) and `PurchaseSupport` (permissions, tax mode, supplier
  ledger writes). It depends on inventory (`StockLedgerService`, `InventorySupport`) and master data.
* **One posting transaction per invoice:** batches and PURCHASE movements through `StockLedgerService`,
  purchase order receipt, due date (bill date + supplier credit days) and the supplier ledger credit.
  The invoice row is locked and its status checked, so it posts once; the supplier's bill number is
  unique per supplier (partial unique index).
* **Tax mode:** INTRA (CGST + SGST) when the store's GST state (its GST registration, else its address)
  equals the supplier's state or the supplier has none; INTER (IGST) otherwise. Rates are stored on
  each line when the invoice is saved.
* **Stock cost** is the taxable value per pack including free goods (GST is input credit). Buying a
  batch again at another rate averages the batch cost; expiry and MRP must match.
* **Returns** lock the invoice and its lines, re-check the returnable quantity and post
  PURCHASE_RETURN movements (stock can't go below zero). **Payments** lock the allocated invoices
  in id order; a cancelled payment releases its allocations with a reversing ledger entry.
* **Approval:** `purchase.approval_required` gates invoice posting; self-approval needs
  `purchase.allow_self_approval`.

## Sales and billing (Phase 7)

* **Package** `com.finsure.pharmacy.sales`: `SalesQueryService` (counter search, FEFO allocation,
  settings, customer account), `invoice/SalesInvoiceService`, `returns/SalesReturnService`,
  `receipt/CustomerReceiptService` and `CustomerLedgerService`, `SalesMath`, `SalesSupport`.
* **One posting transaction per bill** (spec §16): context and permission; idempotency on
  `clientRequestId`; products sold at the store; batch not expired; FEFO (another batch needs
  `SALES_BATCH_OVERRIDE`); discount limit; prescription confirmation; GST; tenders equal to the bill;
  credit limit with the customer row locked; invoice number; SALE movements through
  `StockLedgerService`, whose balance and batch locks make overselling impossible; customer ledger
  debit for the credit part; audit. Bills are never edited: goods come back through credit notes.
* **GST:** prices include GST by default (`billing.pricing_mode`); the taxable value is extracted per
  line and CGST/SGST always add up to the tax. IGST only for a customer with a GSTIN in another
  state. Totals follow `billing.round_off_rule`.
* **Invoice numbers:** `billing.invoice_prefix`/FY/number, gap-free per store or per GST registration
  (`billing.invoice_sequence_scope`), padded to `billing.invoice_number_padding`.
* **Counter UI** (`/pos`): keyboard-first; barcode scans look the product up immediately; quantities
  are re-allocated by the server (FEFO) and kept per product so fast repeated scans add up; settings
  come from `GET /sales/settings` (no CONFIG_VIEW needed).

## Reports and analytics (Phase 9)

* **Framework (`com.finsure.reporting`, shared with future modules).** A report is a `ReportDefinition`
  bean: parameters, columns (typed: text, date, quantity, money, percent; totalled or not) and one SQL
  query whose aliases are the column keys. `ReportEngine` pages, counts, totals and streams that SQL;
  `SqlFilter` adds conditions only for filters actually given.
* **Access.** `ReportAccess` reads the user's permissions once per request for every store in the
  selected context. A report covers the stores where the user holds its permission (or the one
  requested); cost and margin columns appear only when the user holds `INVENTORY_VALUATION_VIEW` in all
  of them. Exports also need `REPORT_EXPORT` (read-only, so it keeps working after the subscription ends).
* **Exports.** Excel (Apache POI, streaming), PDF (OpenPDF, A4 landscape, at most 5,000 rows) and CSV
  (UTF-8 with BOM, formula injection defused). Up to `reports.direct_download_max_rows` rows (default
  5,000) the file is returned at once; larger reports become an `export_jobs` row run by a bounded
  background pool (2 threads, queue 50) with the scope authorized at request time. Files are stored under
  `finsure.storage.local-dir` and recorded in `attachments` with a SHA-256 checksum; only the creator can
  download. A daily job deletes files after `reports.export_retention_days` (job becomes EXPIRED); jobs
  interrupted by a restart are marked FAILED at startup.
* **Dashboard.** `GET /dashboard/business` returns sales, stock, receivables/payables (document totals,
  not accounting) and pending work in aggregate queries, each section only with its permission.
* **Code splitting.** The dashboards (charts) and report screens are loaded on demand; the charts library
  is no longer part of the first page load.

## Email delivery (Phase 10)

* **Outbox.** `NotificationSender.sendEmail` (`OutboxNotificationSender`) inserts an `email_outbox` row
  in the caller's transaction and nudges `EmailDispatcher` after commit. The dispatcher also polls
  every 10 seconds, claims due rows with `FOR UPDATE SKIP LOCKED` (safe with several instances),
  sends them outside any transaction, and records SENT or the error with backoff (1 min, 5 min,
  30 min, 2 h, 6 h; FAILED after `finsure.mail.max-attempts`, default 6). Rows stuck in SENDING for
  10 minutes are requeued; finished rows are deleted after `finsure.mail.retention-days` (30).
* **Transports.** `finsure.mail.transport`: `smtp` (Spring Mail, `spring.mail.*` from
  `FINSURE_SMTP_*`, plain text UTF-8, 10 s timeouts; startup fails without host and sender) or
  `log` (development). The prod profile defaults to `smtp`. The mail health indicator is off so an
  outage does not mark the application down.
* **Console.** `/api/v1/platform/emails` (platform administrators): status and counts, list without
  bodies, resend, cancel, and a synchronous test email; the platform dashboard shows failed emails.

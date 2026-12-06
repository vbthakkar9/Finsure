# Finsure: Improvement Report (after Phase 7)

**Date:** 2026-12-03.
**Scope:** everything built so far, from the platform, SaaS and configuration layers to master data, inventory, purchase, and sales and billing.

**Basis:**
- a full read of the codebase: about 18.8k lines of backend Java, 5.9k lines of backend tests, 2.1k lines of SQL migrations (V1–V11), 15k lines of frontend TypeScript and 0.8k lines of Playwright tests;
- two independent audits, one of security and infrastructure and one of code quality, frontend and tests;
- a comparison against the product specification (`prompt.txt`).

## 1. Executive summary

Finsure's foundations are strong:
- Tenant isolation is enforced by composite foreign keys, not only in code.
- Authorization is centralized and checked against the database on every request.
- Every query uses bind parameters.
- Stock has a single writer with deadlock-free locking.
- The stock, supplier and customer ledgers can only be added to, never edited.
- Idempotent billing and concurrency tests prove there is no overselling.
- 172 backend, 85 frontend and 8 end-to-end tests pass.

What stands between this and a commercial release falls into four groups:

1. **Production blockers.** Email is never sent and live password-reset links are written to the log. nginx loses its security headers on the frontend. Several protections the spec excluded are risky in production. There is no CI.
2. **Compliance gaps a pharmacy needs on day one:**
   - no accounting yet;
   - no GST returns data;
   - no Schedule H1 or narcotic registers;
   - composition-scheme stores are taxed like regular ones;
   - transfers between stores with different GSTINs are not taxed;
   - no expiry claims to suppliers.
3. **Scalability and maintainability debt:**
   - N+1 queries in three list endpoints;
   - no caching of permission and configuration lookups;
   - unindexed `%term%` searches;
   - duplicated JDBC code;
   - the frontend loads about 1.7 MB of JavaScript up front.
4. **Product gaps:**
   - the dashboard has no business numbers;
   - no reports or exports;
   - no product import;
   - no shift or cash closing;
   - no offline counter.

### Top 15 priorities

| # | Item | Type | Severity | Effort |
|---|---|---|---|---|
| 1 | Real email (SMTP) sent after commit; remove secret links from logs | Tech | **Blocker** | S |
| 2 | Fix nginx security-header inheritance; bind the app to localhost; safe default profile | Tech | **Blocker** | S |
| 3 | Revisit the spec's exclusions: session id renewal at login, a CSRF header check, login throttling | Tech (decision) | **High** | S–M |
| 4 | CI pipeline (build, tests, typecheck, lint, dependency audit) | Tech | High | M |
| 5 | Phase 8 accounting: double entry, journals from all documents, backfill | Func | **Blocker for release** | L |
| 6 | GST: GSTR-1 and GSTR-3B data, HSN summary, registers; composition scheme (bill of supply); taxed transfers between GSTINs | Func | **Blocker for release** | L |
| 7 | Schedule H1, X and narcotic registers (patient, doctor, quantity); stop drug licence expiry blocking nothing | Func (compliance) | High | M |
| 8 | Cache permissions and configuration once per request; remove N+1 in 3 lists | Tech | High | M |
| 9 | Idempotency race in POS returns a generic 409; idempotency keys for payments and receipts | Tech | High | S |
| 10 | Business dashboard (today's sales, margin, stock value, near-expiry, receivables, payables) | Func | High | M |
| 11 | Reports and exports (sales, purchase, stock, expiry, GST; CSV, Excel, PDF) | Func | High | L |
| 12 | Product and opening-stock import (CSV or distributor files); purchase import from distributor bills | Func | High | M |
| 13 | Counter: shift open/close with cash tally, hold/resume bill, credit-note redemption, loose-unit sale | Func | High | M |
| 14 | Frontend code splitting, error boundary, ESLint; shared picker and dialog components | Tech | Medium | M |
| 15 | Trigram indexes for searches; missing status and due-date indexes; retention for logs and tokens | Tech | Medium | S |

Effort: S ≈ 1–3 days, M ≈ 1–2 weeks, L ≈ 3+ weeks.

---

## 2. Scorecard

| Area | Rating | Comment |
|---|---|---|
| Multi-tenancy and isolation | ●●●●○ | Composite FKs and context validation; no Postgres row-level security |
| Authorization | ●●●●○ | Centralized and live; 5–8 extra queries per request; mixed styles |
| Authentication and session | ●●●○○ | Strong tokens and BCrypt-12; no session id renewal, CSRF, throttling or MFA (excluded by spec) |
| Data integrity and concurrency | ●●●●○ | Locks, CHECKs and insert-only ledgers; a few check-then-insert races |
| Domain coverage (pharmacy) | ●●●○○ | Strong core flows; accounting, GST returns, registers and reports missing |
| Performance and scalability | ●●○○○ | N+1, no caching, wildcard searches, per-store loops, serialized numbering |
| Code maintainability | ●●●○○ | Clear services, but JDBC/JPA split, duplication, magic strings |
| Frontend UX | ●●●○○ | Fast keyboard POS; big bundle, no offline, mixed form patterns |
| Testing | ●●●○○ | Good ITs on core rules; gaps in UI, dashboard, platform; flaky first e2e run |
| DevOps and operations | ●●○○○ | Good install docs and backup scripts; no CI, metrics, PITR or retention |

---

## 3. Production blockers

**B1. Email is never sent, and secret links are logged.**
- **Status (2026-12-06): fixed in Phase 10** (SMTP through an email outbox with retries; see docs/phase-10-report.md).
- `notification/LoggingNotificationSender` is the only sender. It logs whole messages at WARN, including working password-reset, invitation and account-setup links, kept for 30 days in `logs/finsure.log`.
- Invitation emails are sent inside the database transaction (`InvitationService.create`).
- **Fix:**
  - an SMTP sender (Spring Mail) behind configuration;
  - send after commit (`@TransactionalEventListener(AFTER_COMMIT)`) through an outbox table with retry;
  - log only the recipient and template;
  - keep the logging sender for dev only.

**B2. nginx serves the app without security headers.**
- `deploy/nginx/finsure.conf` sets CSP, HSTS and X-Frame-Options at server level.
- The `location /` and `location /assets/` blocks each add `Cache-Control`. In nginx that cancels inheritance, so `index.html` and the JavaScript are served bare.
- **Fix:** move the headers into an included snippet used in every location. Add `server_tokens off` and HSTS `includeSubDomains`. Document the same headers for IIS.

**B3. Unsafe defaults.**
- `spring.profiles.default: dev`. Starting without a profile gives DEBUG logging, Swagger, an insecure cookie and the dev password default.
- Port 8080 listens on all interfaces, and forwarded headers are trusted, so the IP addresses in audit logs can be spoofed.
- **Fix:** make the base configuration safe, with dev as the opt-in. Set `server.address=127.0.0.1` in prod and bind actuator to a separate local port.

**B4. The bootstrap admin can take over an existing user.**
- `PlatformAdminBootstrap` promotes an existing account with the same email and resets its password.
- **Fix:** bootstrap only when no platform admin exists, refuse an existing tenant email, and force a password change at first login.

**B5. Excluded protections need a business decision.**
- The spec says: no CSRF, no session fixation protection, no rate limiting. They are currently off (`SecurityConfig`: `csrf.disable`, `sessionFixation none`).
- Risks:
  - Several POSTs with no body (grant platform admin, unlock user, suspend member, logout) can be triggered from another site as soon as SameSite changes from Lax.
  - Login, forgot-password and invitation acceptance can be brute-forced.
- **Recommendation:** amend the spec before go-live. Each fix is small and adds no dependency:
  - `request.changeSessionId()` at login;
  - require a custom header such as `X-Requested-With` on state-changing requests;
  - a DB-backed failed-login counter with temporary lockout, and slow responses for forgot-password.

**B6. No CI.**
- No pipeline, no lint (frontend ESLint, backend Checkstyle/Spotless), no coverage, no dependency audit, no Dependabot.
- **Fix:** GitHub Actions or another CI with:
  - `./gradlew clean build` against a Postgres service;
  - `tsc`, `vitest` and `npm run build`;
  - Playwright on main;
  - OWASP dependency-check and `npm audit`.

---

## 4. Technical improvements

### 4.1 Security, beyond the blockers
- **(M)** No absolute session lifetime; only an idle timeout of up to 24 h. Add a maximum lifetime of 12 h, and re-authentication for sensitive actions (granting platform admin, changing a GSTIN or bank details).
- **(M)** No MFA, not even for platform admins. Add TOTP for platform admins and owners.
- **(M)** Forgot-password reveals whether an account exists through response timing. Do the work asynchronously and return in constant time.
- **(M)** A permission denial writes an audit row in a new transaction, which takes a second pool connection. Under load this can exhaust the pool and floods `audit_logs`. Audit denials asynchronously and aggregate repeats.
- **(L)** BCrypt's 72-byte limit is checked by characters (multi-byte passwords are silently truncated).
- **(L)** The session revocation check ignores member status.
- **(L)** GST registration and module reads only need membership, not a permission.
- **(L)** Add defence in depth with Postgres row-level security on `organization_id`, set per transaction from the validated context.
- **(L)** Unhandled framework exceptions (unsupported media type, missing header) return 500 with an ERROR log. Map them to 4xx.
- **(L)** `prompt.txt` (product requirements) is committed at the repo root. Move it to `docs/` or a private location.

### 4.2 Architecture and code
- **Two persistence styles.**
  - Phases 1–4 use JPA and MapStruct, which the spec mandates. Phases 5–7 use about 250 raw SQL blocks, reading rows into `Map.of(...)` and casting values.
  - `Map.of` throws on a null value, so code works around it (`CustomerReceiptService` uses a random UUID placeholder).
  - **Recommendation:** keep JDBC where locking and SQL clarity matter, but add:
    - typed row records with reusable `RowMapper`s;
    - one repository class per aggregate, taking SQL out of services;
    - `batchUpdate` for line inserts;
    - a shared `ListQuery`/`Page` helper for the count plus page boilerplate (repeated 16 times).

    Or adopt jOOQ for type-safe SQL. Document the chosen rule in `architecture.md`.
- **Duplication:**
  - the `Header` loader class is copied 4 times;
  - `instant()` 5 times; `checkVersion` twice (sales depends on the purchase package);
  - supplier vs customer ledger and payment vs receipt services are about 80% the same.
  - **Recommendation:** a common `documents` package with `DocumentHeader`, `DocumentNumbering`, `PartyLedger<T>`, `Allocations` and `AuditHelper`; `InventorySupport`, `PurchaseSupport` and `SalesSupport` become thin.
- **Magic strings:**
  - `"ACTIVE"` appears 101 times, and document statuses are strings everywhere;
  - 41 configuration keys are typed as literals (61 uses);
  - permission codes are mixed constants and literals.
  - **Recommendation:** enums for statuses and movement or entry types, a `ConfigKeys` class, and a `Permissions` registry checked against the database at startup.
- **Big services:** `InventoryDocumentService` (803 lines), `PurchaseInvoiceService` (640), `SalesInvoiceService` (512). Split each into a validator, calculator, poster and query/DTO assembler.
- **SQL in controllers:** `RoleController` and `SessionAdminController` inject `JdbcTemplate` directly. Move that SQL into services.
- **Two authorization styles:** `@PreAuthorize` and in-service checks. No gap was found, but new endpoints can't be verified at a glance. Add an ArchUnit test: every `@RestController` method either has `@PreAuthorize` or calls a service whose public method checks permissions; or use deny-by-default.
- **Spec deviations to record:**
  - Testcontainers was replaced by a local PostgreSQL (your decision); CI should use a Postgres service.
  - MapStruct is used once.
  - There are no warehouses (your decision); spec test scenario 10 ("warehouse-enabled stores") is therefore not covered.

### 4.3 Performance and scalability
- **(H) N+1 in lists.** `SupplierPaymentService.list`, `CustomerReceiptService.list` and `SalesReturnService.list` run 2–3 queries per row, about 50–75 extra queries for a page of 25. **Fix:** a single join plus a grouped child query.
- **(H) No request-level caching.**
  - A typical store-scoped request already runs 5–8 database queries before business work (session, user, membership, store, permission CTE, session update).
  - Each configuration read is 2 more queries.
  - Each `can()` is another CTE: `PurchaseInvoiceService.toDto` alone runs about 11 permission and configuration queries.
  - **Fix:** a request-scoped memo of the resolved context, the effective permission set (one CTE query, then set lookups) and the configuration snapshot. This still satisfies "permission changes take effect on the next request", the spec's rule.
- **(M) Per-store loops.** `storesWith`, `canAll` and `MeService.contextTree` check each store separately. **Fix:** one query returning permissions for all accessible stores.
- **(M) Wildcard searches.** 49 `LIKE '%term%'` filters, with no `pg_trgm` or GIN indexes. Product search at the counter will slow down as catalogues reach 20–50k SKUs. **Fix:** `pg_trgm` GIN indexes on product name, generic name and code, customer and supplier name, and document numbers; prefix search for codes.
- **(M) Catch-all filters** (`CAST(:x AS uuid) IS NULL OR col = :x`) push Postgres to generic plans. **Fix:** build WHERE clauses dynamically from the filters actually supplied.
- **(M) Missing indexes:**
  - `purchase_invoices (organization_id, status, due_date)`;
  - partial indexes on sales and purchase invoices with outstanding > 0;
  - `purchase_orders (store_id, status)`;
  - `stock_movements (store_id, occurred_at)`.
- **(M) Every list runs two queries.** Use `count(*) OVER ()` in one query, or keyset paging for ledgers and history.
- **(M) Invoice numbering serializes a store.** The gap-free number row is locked from early in the sale until commit, so terminals in a busy store queue. **Fix:** take the number as the very last step before commit; consider a per-terminal series for large chains.
- **(L)** Supplier and customer ledgers return a year of entries without paging.
- **(L)** Correlated `line_count` subqueries in lists.

### 4.4 Data integrity and concurrency
- **(H) POS idempotency race.** Checking `client_request_id` and then inserting means two concurrent retries end in a generic 409 `DATA_CONFLICT` instead of returning the bill. **Fix:** `INSERT … ON CONFLICT DO NOTHING RETURNING`, or catch the duplicate and return the existing invoice.
- **(M) No idempotency keys on payments and receipts.** A double submit records two payments. **Fix:** a `clientRequestId` like sales.
- **(M) Constraint races reported generically.** Unique-constraint violations are always "DATA_CONFLICT" with no field: supplier bill number, customer mobile and GSTIN, product codes, barcodes, batch numbers, pending invitations. **Fix:** map constraint names to error codes and fields in `GlobalExceptionHandler`.
- **(M) No retention:**
  - `audit_logs` (append-only, five indexes, unpartitioned), `login_audit_logs`, used or expired tokens, notifications and invitations grow forever.
  - **Fix:** monthly partitions for audit logs, a retention job for tokens and notifications, and a documented audit retention period (for example 8 years for financial records).
- **(L)** Unused tables (`attachments`, `import_jobs`, `export_jobs`): implement them (see functional §5.6) or drop them.
- **(L)** Floating-point money in the frontend (`toFixed` maths in the cart). The server is authoritative, but use integer paise or a decimal library to avoid rare off-by-one-paisa displays.

### 4.5 Frontend
- **(H) No code splitting.** 46 eager route imports; the first load is about 1.67 MB of JavaScript (recharts is used only by the dashboards). The size warning is silenced. **Fix:** `React.lazy` per route group, a separate chart chunk, and only the Latin font subsets.
- **(H) No error boundary.** A render error white-screens the app, including the counter mid-bill. **Fix:** route-level error boundaries; persist the POS cart in `sessionStorage`.
- **(M) Duplicated components:**
  - 5 near-identical search pickers, 2 `RejectDialog`s, several `Row` and `Field` helpers;
  - 60 hand-written query-key invalidations.
  - **Fix:** `EntityAutocomplete<T>`, shared dialogs, and a query-key factory per resource.
- **(M) Two form styles.** react-hook-form with zod (Phases 1–4) vs `useState` validation (Phases 5–7), and validation rules duplicated by hand from the server. **Fix:** standardize on react-hook-form with zod (the spec's stack) for the document forms.
- **(M) No lint or format tooling.** Add ESLint (react-hooks, jsx-a11y) and Prettier.
- **(M) The counter needs HTTPS.** `crypto.randomUUID()` throws over plain HTTP on a LAN IP (a common counter setup). **Fix:** a fallback UUID generator, and document HTTPS for counters.
- **(L)** Hard-coded English and fixed date formats, while the `general.date_format` setting exists. Use the settings, and prepare i18n (Hindi or Gujarati invoices are a selling point).
- **(L)** Shortcuts aren't announced to screen readers; add an on-screen shortcut help (F1).

### 4.6 Testing and quality
- **(M) Not covered:**
  - backend: dashboard, notifications, session administration, `SalesQueryService`, ledger opening logic, concurrency of numbering, idempotency and credit limit;
  - frontend: platform pages, users, stores, settings, and the list pages of sales, purchase and inventory.
- **(M) E2E:**
  - 8 specs with one long journey each and no retries;
  - the first run after the server starts often times out (recorded in four phase reports);
  - test tenants pile up in the dev database.
  - **Fix:** a global-setup warm-up, one retry in CI, a dedicated e2e database recreated per run, and shorter focused specs.
- **(L)** Bean Validation messages are framework defaults (18 of 394 annotations have a message). Add `messages.properties` with user-friendly text.
- **(L)** OpenAPI coverage is about 47% (`PlatformAdminController` 0 of 16, `PurchaseController` 6 of 25). Annotate all endpoints and publish the spec as a CI artifact.

### 4.7 Operations and observability
- **(M) Monitoring.** Add Micrometer with a Prometheus registry and business metrics (bills per minute, posting latency, lock waits), JSON logs, and tenant, organization and user in the logging context. Add an access log.
- **(M) Backups.** Daily `pg_dump` only, so up to 24 h of data loss, unencrypted, with no off-site copy and no restore test. **Fix:**
  - WAL archiving for point-in-time recovery (pgBackRest or barman);
  - encrypted off-site copies;
  - a monthly automated restore test;
  - a documented upgrade and rollback runbook.
- **(M) Database:**
  - a separate migration role, so the runtime user has no DDL rights;
  - connection-pool timeouts and leak detection;
  - a Postgres `statement_timeout`.
- **(L) Multi-node readiness.** The scheduler needs ShedLock (or a DB lock) before running two nodes.

---

## 5. Functional improvements

### 5.1 Compliance and legal (India). Highest business value.
1. **Accounting (Phase 8, not started).** The spec requires:
   - chart of accounts, journals, cash and bank books;
   - payment, receipt and contra vouchers;
   - trial balance, P&L and balance sheet;
   - day book, financial years and period locking.

   Purchases, sales, returns, payments, receipts and stock adjustments must post balanced journals (spec scenarios 15 and 16, accounting side). Documents already posted need backfilled journals.
2. **GST returns data (Phase 8):**
   - GSTR-1 (B2B, B2CS, B2CL, credit and debit notes, HSN summary, document summary);
   - GSTR-3B (outward tax, input tax credit from purchases);
   - sales and purchase registers;
   - input tax credit vs GSTR-2B reconciliation (import the 2B JSON).

   Per GSTIN, and stating clearly that this is data preparation, not filing.
3. **Composition-scheme stores.** `organization_gst_registrations.registration_type` can be COMPOSITION, but billing still charges GST. Composition dealers must issue a "bill of supply" without tax, and can't claim input credit. **Fix:** a tax mode per registration.
4. **Transfers between stores with different GSTINs.** Under GST these are supplies between distinct persons and need a tax invoice (or delivery challan) with GST, and an e-way bill above ₹50,000. Transfers currently move stock at cost with no tax. **Fix:** a transfer invoice when the GSTINs differ (IGST between states), with input credit on receipt.
5. **Schedule H1, X and narcotic registers.** Indian rules require recording, for H1 drugs, the patient name and address, doctor name and registration, drug, batch and quantity, kept for 3 years; narcotics need stricter registers. Billing stores only a "prescription seen" tick (your decision for Phase 7). **Fix:** capture patient and doctor at billing for H1, X and narcotic items, plus register reports.
6. **Drug licence validity.** Store, supplier and customer drug licence numbers are stored without expiry dates. Add expiry dates and alerts. Optionally block purchases from suppliers with expired licences and B2B sales to customers with expired licences.
7. **E-invoicing (IRN) and e-way bill** for B2B sales above the turnover threshold. Generate the JSON first; integration through a GSP can follow.
8. **Price control (DPCO/NPPA).** Alert when a batch MRP exceeds the product's notified ceiling price. Record MRP revisions.

### 5.2 Counter (Phase 7 follow-ups)
- **Shift and cash management:** open the drawer with a float, close with denomination-wise counting, expected vs counted cash, and a shift report per cashier. A daily need in pharmacies; nothing exists yet.
- **Hold and resume bills,** and several open bills per terminal.
- **Credit note redemption** as a tender at the counter, and customer advances usable at the counter. Today a credit note only reduces the customer's ledger balance.
- **Loose-unit sales** (strips cut into tablets), postponed by your decision. Very common in Indian retail; plan it next.
- **Substitutes:** offer same-composition products when an item is out of stock, with margin shown to the owner.
- **Customer-specific prices and discounts,** loyalty points, doctor master and doctor-wise sales.
- **Bill sharing** by WhatsApp or SMS (link or PDF), and reprint with a "duplicate" mark.
- **Rework the negative-stock setting.** `inventory.negative_stock_allowed` exists but is never read (batch quantities can't go negative). Hide it, or implement "sell now, assign batch later".
- **Store price vs batch price.** A sale uses the batch's selling price, set at purchase. Changing the store price later doesn't affect batches already in stock, which surprises owners. **Fix:** decide which wins (store price capped at batch MRP is the usual expectation) and show it in the product's store prices.
- **Manual batch choice is lost when the quantity changes** (FEFO re-allocation). Keep manual lines fixed.
- **Bill cancellation the same day** by a manager, as a full credit note with a reason, before the shift closes.

### 5.3 Inventory
- **Expiry and breakage claims to suppliers.** Purchase returns work only against an invoice within 180 days, but expired goods are claimed after expiry, often in bulk per supplier. **Fix:** an "expiry return" document per supplier from the expiry report, with a supplier credit note.
- **Two-step transfers** (dispatch, then receive, with in-transit stock and shortage handling), plus the GST point in §5.1.
- **Optional warehouses and rack locations** (spec scenario 10; deferred by your decision). Shelf location exists only on store settings.
- **Reorder to purchase order:** turn reorder suggestions into draft POs per supplier (last supplier, best rate).
- **Stock freeze during counts,** and a cycle-count plan (category or rack rotation).
- **Barcode label printing** for in-store codes and batch labels.

### 5.4 Purchase
- **Import distributor bills** (CSV or Excel templates from the common distributor formats). The biggest time saver: pharmacies enter 20–100 lines per bill.
- **Supplier debit and credit notes not tied to goods** (rate difference, scheme claims, expiry claims).
- **Allocate advances** to later invoices, and set supplier opening balances against invoices.
- **Price history** per product and supplier, best-rate hints, PTR vs rate checks, and a margin warning when the selling price is below cost.
- **Approval rules** by amount (e.g. only bills above ₹50,000 need approval).

### 5.5 Customers and receivables
- **Allocate advances and credit notes** to later bills; set opening balances against bills.
- **Ageing report** (0–30, 31–60, 61–90, 90+ days), payment reminders by SMS or WhatsApp, and statement PDFs.
- **Patient profiles** (family members, chronic medicines), refill reminders. These must stay separate from the future HMS patient record (spec §12).

### 5.6 Reports, dashboard and data movement (Phase 9 and earlier)
- **Dashboard has no business numbers.** It shows only store counts and audit events. Add:
  - today's sales and margin, bills, average bill;
  - top products, stock value, near-expiry value, low-stock count;
  - receivables and payables;
  - pending approvals.

  Store-wise and consolidated.
- **Reports:**
  - sales by day, product, category, manufacturer, cashier and payment mode;
  - purchase register;
  - margin and profit by product;
  - slow and fast movers, dead stock;
  - batch-wise sales and purchases; supplier-wise expiry.

  All with CSV, Excel and PDF export (the `export_jobs` table exists but is unused).
- **Product master import and bulk update** (postponed in Phase 4), and opening-stock import. Essential for onboarding pharmacies with 5–20k SKUs.
- **Attachments:** supplier bill scans, prescriptions and licences (the `attachments` table exists but is unused).

### 5.7 SaaS and administration
- **Plan limits on usage:** maximum products, monthly bills and storage, plus usage reports for the platform admin.
- **Tenant data export** (exit) and tenant deletion with retention rules.
- **Real email** (blocker B1) and optional WhatsApp/SMS providers, configurable per tenant.
- **In-app notifications** for near-expiry, low stock, pending approvals, overdue receivables and payables, and subscription end.

### 5.8 UX
- One consistent document layout (header, lines, totals, action bar) across the inventory, purchase and sales screens.
- A help panel with keyboard shortcuts (F1), and printable A4 documents (purchase orders, debit notes, credit notes, receipts).
- Settings screens that explain business effects ("Approval required: adjustments wait for a manager").
- Mobile-friendly views for owners (dashboard, approvals, stock lookup).

---

## 6. Correctness issues found in existing features

| # | Issue | Where | Impact | Fix |
|---|---|---|---|---|
| C1 | Transfers between stores with different GSTINs carry no GST | `InventoryDocumentService` (TRANSFER) | Tax non-compliance | Transfer invoice or challan when the GSTINs differ (§5.1.4) |
| C2 | Composition-scheme registrations still charge GST | `SalesInvoiceService` | Wrong invoices | Bill of supply mode |
| C3 | `negative_stock_allowed` setting has no effect | `V7` keys, `SalesInvoiceService` | A misleading setting | Hide it or implement it |
| C4 | POS retry race returns a generic 409 | `SalesInvoiceService.create` | The cashier sees an error although the bill exists | `ON CONFLICT` and return the existing bill |
| C5 | Payment and receipt double submit creates duplicates | supplier payments, customer receipts | Wrong balances | Idempotency key |
| C6 | Store price changes don't reach batches in stock | sales price = batch selling price | Owner confusion, wrong price | Define the price precedence |
| C7 | Expiry returns are impossible after the 180-day window | `PurchaseReturnService` | Can't claim expired stock | Expiry claim document |
| C8 | Manual batch choice is reset when the quantity changes | `PosPage` re-allocation | Wrong batch sold | Keep manual lines |
| C9 | Unique-constraint races show "DATA_CONFLICT" with no field | `GlobalExceptionHandler` | Poor error messages | Map constraint names to errors |
| C10 | Email sent inside the transaction (and only logged) | `InvitationService`, reminders | Lost or duplicated emails | Outbox sent after commit |

---

## 7. Suggested roadmap

**Now (before Phase 8, about 2 weeks)**
- Blockers B1–B4 and B6.
- Decision on B5 and its implementation.
- C4, C5 and C9.
- Request-level permission and configuration caching, and the N+1 fixes.
- Trigram and status indexes, and retention jobs.
- Error boundaries and code splitting.

**Next (Phases 8–9 as planned, extended)**
- Phase 8 accounting and GST, including:
  - journal backfill;
  - composition scheme (C2);
  - taxed transfers (C1);
  - Schedule H1 and narcotic registers;
  - licence validity.
- Phase 9 reports, the business dashboard and exports.
- Product and opening-stock import, and distributor bill import.

**Later (Phase 10–11 and product depth)**
- Counter: shift and cash closing, hold bills, credit-note redemption, loose-unit sale, substitutes.
- Expiry claims, two-step transfers, reorder to PO.
- Monitoring, point-in-time backups, CI hardening, MFA.
- Offline-tolerant counter, i18n, WhatsApp and SMS integration.
- E-invoice and e-way bill JSON.

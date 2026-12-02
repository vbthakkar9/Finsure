# Phase 5 Report: Inventory

**Date:** 2026-12-02. **State:** implemented and verified, not committed.

## Business requirements

Each store needs to know what it holds, batch by batch, and every change must be traceable:

* **Batches** with batch number, manufacturing and expiry dates, MRP, cost, selling price,
  supplier, received and available quantity.
* **Stock balance** per store and product, and an **insert-only stock ledger** of movements.
* **Opening stock**, so a pharmacy can go live before purchases exist (Phase 6).
* **Adjustments** and **write-offs** of damaged or expired stock, with the approval setting.
* **Stock count** and reconciliation.
* **Transfers** between stores of the organization.
* **Expiry management:** expired stock and stock expiring within 30, 60 or 90 days or the alert
  period, with a supplier filter.
* **Low-stock alerts and reorder suggestions** from the store's levels.
* **Stock valuation.**

Decided with the user:

* **Opening stock document** is how stock first enters the system.
* **Also in scope:** stock count, store transfers, low-stock and reorder, damaged/expired
  write-off.
* **The store is the stock location.** There are no warehouse tables. This is the spec's
  "warehouse functionality disabled" mode, and no warehouse is ever required.
* **Valuation:** each batch keeps its own cost (FIFO), and each store and product keeps a moving
  weighted-average cost. `inventory.valuation_method` chooses the headline figure.

## Architecture decisions

* **Package** `com.finsure.pharmacy.inventory`, with three parts:
  * `stock`: `StockLedgerService`, `StockPosting`, `MovementType`, `StockMath`;
  * `document`: `InventoryDocumentService`;
  * `report`: `InventoryQueryService`.

  Shared pieces are `InventorySupport` (permissions, store contexts, store-local date, document
  numbers), `InventoryController` and `dto/InventoryDtos`.
* **One writer of stock.** `StockLedgerService.post` is the only code that changes batch
  quantities or balances. It writes each change together with its `stock_movements` row, in the
  caller's transaction (MANDATORY). Purchases and sales will post through it.
* **Locking and concurrency:**
  * Balance rows are locked first, ordered by store and product. Existing batches are locked
    next, ordered by id. New batches are created while their balance row is locked.
  * The fixed order means concurrent postings can't deadlock, including two opposite transfers
    between the same stores.
  * Outflows larger than the batch quantity are refused (`INSUFFICIENT_STOCK`), and
    `CHECK (quantity_available >= 0)` backs this up.
* **Posting only once.** The document row is locked (`FOR UPDATE`) and its status checked before
  posting. `UNIQUE (reference_type, reference_line_id, batch_id)` on movements backs this up.
* **Count variance** is computed inside the ledger, after the batch is locked, as counted minus
  the current quantity. Stock that moves while counting is therefore reconciled correctly.
* **JDBC** is used for all inventory reads and writes. Rows are locked explicitly, and no JPA
  entity state can go stale between the lock and the update.
* **Context:** documents are created in the header store. Reads cover the header store, or every
  accessible store where the user holds the permission. Costs appear only with
  `INVENTORY_VALUATION_VIEW`.
* **Dates:** expiry is judged by the store's date (`general.timezone`). A batch is expired when
  its expiry date is before today.
* **Document numbers** are gap-free per store, type and financial year (for example
  `ADJ/26-27/00001`), using `NumberSequenceService` and `general.financial_year_start_month`.

## Database changes (V9)

| Table | Purpose |
|---|---|
| `stock_batches` | One batch of a product at a store. Batch number unique per store and product (case-insensitive). Selling price ≤ MRP, mfg date ≤ expiry, quantity available ≥ 0. Supplier is optional. |
| `stock_balances` | One row per store and product: quantity and moving weighted-average cost. |
| `stock_movements` | The ledger. Insert-only (trigger), with an identity `seq` for ordering. Holds the signed quantity, unit cost, value, batch and product balance after, and a reference to the document line. |
| `inventory_documents` | Opening, adjustment, write-off, count, transfer. Status, approval, posting and cancellation trail. A transfer needs a different target store. |
| `inventory_document_lines` | A product with either an existing batch or new-batch details (opening stock), the quantity, the system and counted quantity (count), a reason code and remarks. |

V9 also adds:

* **`uq_stores_id_org`** on `stores`, so stock tables use composite FKs `(store_id, organization_id)`.
* **Permissions** (module PHARMACY, store level):

  | Permission | Read-only | Allows |
  |---|---|---|
  | `INVENTORY_VIEW` | yes | balances, batches, ledger, expiry, reorder |
  | `INVENTORY_VALUATION_VIEW` | yes | costs and valuation |
  | `INVENTORY_OPENING` | no | opening stock |
  | `INVENTORY_ADJUST` | no | adjustments, write-offs, counts |
  | `INVENTORY_APPROVE` | no | approving and rejecting |
  | `INVENTORY_TRANSFER` | no | transfers from the store |

* **Grants:** Owner, Administrator and Store manager get all six. Accountant gets VIEW and
  VALUATION_VIEW. Billing operator gets VIEW.
* **Configuration keys:** `inventory.allow_self_approval` (default false). Document prefixes
  `inventory.opening_prefix`, `adjustment_prefix`, `write_off_prefix`, `count_prefix` and
  `transfer_prefix` (OPN, ADJ, WOF, CNT, TRF).

V9 applied cleanly to the existing `finsure_dev` database; no reset was needed.

## API contracts (`/api/v1`)

| Endpoint | Permission |
|---|---|
| `GET /stock?q&categoryId&filter&storeId&page&size` (filter ALL, IN_STOCK, ZERO, LOW, EXPIRED) | `INVENTORY_VIEW` (value with `INVENTORY_VALUATION_VIEW`) |
| `GET /stock/products/{productId}/batches?storeId&includeEmpty` | `INVENTORY_VIEW` |
| `GET /stock/ledger?productId&batchId&storeId&type&from&to&referenceId&page&size` | `INVENTORY_VIEW` |
| `GET /stock/expiry?bucket&supplierId&storeId&page&size` (bucket EXPIRED, D30, D60, D90, ALERT; returns counts of every bucket) | `INVENTORY_VIEW` |
| `GET /stock/reorder?q&storeId&page&size` | `INVENTORY_VIEW` |
| `GET /stock/valuation?q&storeId&page&size` | `INVENTORY_VALUATION_VIEW` |
| `GET /inventory-documents?type&status&q&storeId&page&size`, `GET /inventory-documents/{id}` | `INVENTORY_VIEW` at the store (or the transfer's target store) |
| `POST /inventory-documents` (header store), `PUT /inventory-documents/{id}` (draft, with version) | permission of the type |
| `PUT /inventory-documents/{id}/counts` (draft count) | `INVENTORY_ADJUST` |
| `POST /inventory-documents/{id}/submit` | permission of the type |
| `POST /inventory-documents/{id}/approve`, `…/reject` (with reason) | `INVENTORY_APPROVE` |
| `POST /inventory-documents/{id}/cancel` (draft or pending) | permission of the type or `INVENTORY_APPROVE` |

The document response includes `actions` (`edit`, `submit`, `approve`, `reject`, `cancel`,
`needsApproval`), so the UI shows only what the server allows.

**New error codes:**

* `INSUFFICIENT_STOCK`, `BATCH_EXPIRED`, `BATCH_MISMATCH`, `BATCH_REQUIRED`
* `BATCH_NO_REQUIRED`, `EXPIRY_REQUIRED`, `MRP_REQUIRED`, `COST_REQUIRED`, `PRICE_REQUIRED`
* `QUANTITY_REQUIRED`, `INVALID_QUANTITY`, `QUANTITY_NOT_WHOLE`, `REASON_REQUIRED`, `INVALID_DATE`
* `TARGET_REQUIRED`, `SAME_STORE`, `STORE_REQUIRED`
* `NO_LINES`, `NOTHING_TO_COUNT`, `NOTHING_COUNTED`
* `INVALID_STATUS`, `SELF_APPROVAL_NOT_ALLOWED`

Line errors name the field as `lines.{i}.{field}`.

## Frontend screens

* **Navigation:** an **Inventory** entry (needs `INVENTORY_VIEW`). Its tabs are Stock, Documents,
  Stock ledger, Expiry, Reorder and Valuation; Valuation is shown only with the permission.
* **Stock** (`/inventory`):
  * a server-paged table with search and a filter (in stock, low, out of stock, expired);
  * saleable quantity, batches, next expiry, Low and Expired alerts, and value when permitted;
  * an Opening stock button at a store.
* **Product stock** (`/inventory/products/:id`, also a **Stock** tab on the product page):
  batches with colour-coded expiry, and the product's ledger.
* **Documents** (`/inventory/documents`):
  * type and status filters (kept in the URL);
  * a **New document** menu showing only the types the user may create. At organization level a
    hint asks the user to select a store.
* **Document form** (`/inventory/documents/new?type=…`, `/:id/edit`):
  * product search, then batch selection showing expiry and stock;
  * new-batch fields for opening stock (MRP and selling price are prefilled from the product);
  * reason codes, target store for transfers, category for counts;
  * client validation that mirrors the server, and server field errors shown in the line cell.
* **Document detail** (`/inventory/documents/:id`):
  * a summary with the full trail (created, submitted, approved, posted, cancelled), lines, and
    the movements once posted;
  * Submit (labelled "Submit for approval" or "Submit and post"), Approve, Reject (with a
    reason) and Cancel, each confirmed, each shown only when allowed;
  * a note when the user must leave approval to someone else.
* **Count sheet:**
  * one input per batch; Enter moves to the next line;
  * a live difference against the current quantity and whole-pack checks;
  * Submit is disabled while counts are unsaved.
* **Expiry:** bucket cards (count, packs, value) that filter the table, and a supplier filter.
  **Reorder:** suggestions. **Valuation:** totals (headline method, the other method, expired
  value) and a per-product table.
* **`ServerDataTable`:** the search box is now optional, so the ledger has no search box that
  does nothing.

## Business rules

* **Every stock change writes a movement.** Movements are never updated or deleted.
* **Stock never goes negative here.** Outflows are checked when saving (early feedback) and again
  when posting (authoritative).
* **Batches:**
  * Opening and transfer-in can't bring in expired stock.
  * The mfg date must be before today and the expiry date.
  * Selling price and cost must not exceed the MRP.
  * The same batch number with a different expiry, MRP or cost is refused (`BATCH_MISMATCH`). The
    same details add to the existing batch.
* **Quantities** are in packs, with up to 3 decimals. Products that aren't sold loose need whole
  packs.
* **Approval:**
  * Adjustments, write-offs and counts need approval when `inventory.adjustment_requires_approval`
    is on at the store (default on).
  * The creator or submitter can't approve unless `inventory.allow_self_approval` is on.
  * Quantities are re-checked at approval.
* **Write-offs** of expired batches are posted as EXPIRY_WRITE_OFF, others as DAMAGE_WRITE_OFF.
* **Counts** snapshot every batch in stock (optionally one category). Uncounted lines are
  skipped.
* **Transfers:**
  * Only to another active store of the same organization.
  * Expired batches can't be transferred.
  * The target gets a matching batch with the same number, expiry, MRP and cost, so value is
    unchanged.
  * Posting is immediate; there is no in-transit state.
* **Weighted-average cost:** after a receipt it is `(q·avg + in·cost)/(q+in)`. Outflows keep the
  average. A receipt into empty stock sets it to the receipt's cost.
* **Reorder:**
  * A product is listed when saleable (non-expired) stock is below the minimum or at or below the
    reorder level of `store_product_settings`.
  * The suggestion is the reorder quantity, or enough to get above the reorder level (whole
    packs).
* **Read-only mode:** all reads keep working after the subscription ends, and every write is
  refused (`SUBSCRIPTION_ENDED`).

## Source files created

* **Migration:** `backend/src/main/resources/db/migration/V9__inventory.sql`
* **Backend** (`com.finsure.pharmacy.inventory`):
  * `InventorySupport`, `InventoryController`, `dto/InventoryDtos`
  * `stock/{StockLedgerService, StockPosting, MovementType, StockMath}`
  * `document/InventoryDocumentService`
  * `report/InventoryQueryService`
* **Frontend:**
  * `types/inventory.ts`, `api/inventory.ts`
  * `features/inventory/{documentRules.ts, InventoryParts.tsx}`
  * pages: `pages/inventory/{StockPage, ProductStockPage, InventoryDocumentsPage, InventoryDocumentFormPage, InventoryDocumentDetailPage, InventoryReportPages}.tsx`
  * changed: `AppRoutes`, `navigation`, `ProductDetailPage` (Stock tab), `ServerDataTable` (optional search)
* **Tests:**
  * backend `pharmacy/inventory/`: `InventoryTestSupport`, `OpeningStockIT`, `StockAdjustmentIT`, `StockCountAndTransferIT`, `StockLedgerIT`, `InventoryReportsIT`, `InventoryAccessIT`, `InventoryRulesTest`
  * frontend: `features/inventory/documentRules.test.ts`, `pages/inventory/InventoryDocumentDetailPage.test.tsx`
  * e2e: `e2e/inventory.spec.ts`
* **Docs:** `docs/database.md` (inventory ER diagram, immutability), `docs/architecture.md`
  (inventory section), this report.

## Test results

| Suite | Before | After | Result |
|---|---|---|---|
| Backend (`./gradlew clean build`, PostgreSQL `finsure_test`) | 124 | 147 | all pass |
| Frontend unit (Vitest) | 56 | 68 | all pass; `tsc` and `npm run build` clean |
| Playwright (JAR on 8081, preview on 4173, `finsure_dev` migrated to V9) | 5 | 6 | all pass (on the second run; the first run after the JVM start timed out in shared setup steps, as noted before) |

**Mandatory scenarios covered:**

* **13, concurrent operations can't oversell:** four parallel write-offs of 4 packs from a batch
  of 10 give exactly two successes and 2 packs left. The balance equals the sum of movements.
* **12, negative stock restrictions:** outflows above the batch quantity are refused when saving
  and when approving.
* **11, expired stock:** it can't be brought in, can't be transferred, isn't counted as saleable,
  and is written off as EXPIRY_WRITE_OFF.
* **6, tenant isolation:** another tenant's documents, batches and stock are invisible or
  refused.
* **3, unauthorized stores:** a billing operator sees only their store and can't adjust or see
  costs.
* **Read-only mode**, plus unauthenticated requests refused.

## Known issues and notes

* **`inventory.negative_stock_allowed` and `inventory.batch_selection` (FEFO/manual)** concern
  sales. Billing (Phase 7) will use them. Batch quantities never go negative in this phase.
* **Transfers post immediately**, out of the source and into the target in one transaction.
  There is no in-transit or receive step.
* **Counts don't freeze stock.** Differences are posted against the quantity at posting time,
  which reconciles movements made during the count. Any stock change made after the count was
  physically taken is therefore absorbed too, so counts are best posted promptly.
* **Valuation is as of now.** There is no as-of-date valuation yet. The ledger holds the data for
  it, and reports come in Phase 9.
* **Opening stock can be entered at any time** by holders of `INVENTORY_OPENING`. It is audited
  and numbered, and is not restricted to a go-live date.
* **The E2E journey** uses `inventory.allow_self_approval` for a single-person store. Approval by
  a second user is covered by `StockAdjustmentIT`.

## Next phase

**Phase 6, purchase:**

* purchase orders, goods receipts and purchase invoices that create batches through
  `StockLedgerService` (PURCHASE);
* purchase returns (PURCHASE_RETURN);
* free quantity and discounts;
* the supplier ledger and outstanding balance.

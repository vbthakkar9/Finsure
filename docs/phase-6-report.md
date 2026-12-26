# Phase 6 Report: Purchase

**Date:** 2026-12-02. **State:** implemented and verified, not committed (Phase 5 is also still uncommitted).

## Business requirements

The pharmacy buys from distributors and must know what it holds and what it owes:

* **Purchase orders** (optional) to plan what is expected from a supplier.
* **Purchase invoices** (supplier bills) with batches, free quantity, discounts and GST, which bring
  stock in.
* **Purchase returns** (debit notes) of goods sent back to the supplier.
* **Supplier payments**, allocated to invoices.
* **Supplier ledger** with outstanding and overdue invoices.

Decided with the user:

* **Purchase orders are optional; posting the invoice does everything.** One step creates the stock and
  the payable, which is how most Indian pharmacies do inward. There is no separate goods receipt.
* **Basic supplier payments are in scope.** Cash, bank transfer, UPI, cheque and card, with
  allocations. Journal entries come in Phase 8.
* **Returns are made against a posted invoice.** Quantities are limited to what was bought (and is
  still in stock).
* **`purchase.approval_required` gates invoice posting.** Approval works the same way as stock
  adjustments.

## Architecture decisions

* **Package** `com.finsure.pharmacy.purchase`:
  * `order/PurchaseOrderService`, `invoice/PurchaseInvoiceService`, `returns/PurchaseReturnService`
  * `payment/SupplierPaymentService`, `ledger/SupplierLedgerService`
  * `PurchaseMath` (amounts), `PurchaseSupport` (permissions, tax mode, ledger writes, audit)
  * `PurchaseController`, `dto/PurchaseDtos`
* **Reuse of Phase 5:**
  * All stock goes through `StockLedgerService` (movement types PURCHASE and PURCHASE_RETURN).
  * Contexts, store-local dates and document numbers come from `InventorySupport`. Its `nextNumber`
    now takes any sequence and prefix key.
* **One transaction per posting.** Posting an invoice does all of this together, or nothing:
  * stock batches and movements;
  * the purchase order's received quantities and status;
  * the due date (bill date + supplier credit days);
  * a supplier ledger credit;
  * the audit entry.
* **No double posting:**
  * The invoice row is locked (`FOR UPDATE`) and its status checked before posting.
  * A partial unique index stops the same supplier bill number from being entered twice (cancelled and
    rejected entries don't count).
  * `UNIQUE (entry_type, reference_id)` on the ledger stops one document from writing two ledger entries.
* **GST (line level):**
  * Within the state, CGST and SGST are each half the rate. Between states, IGST is the full rate.
    Cess applies only when `gst.cess_enabled` is on.
  * Within the state means the store's GST state (its GST registration, else its address) equals the
    supplier's state, or the supplier has no state.
  * The rate is stored on each line, so a later rate change doesn't alter saved invoices.
  * The net amount is rounded to the nearest rupee, and the round-off is stored.
* **Stock cost** depends on the store's GST scheme. Free goods lower the cost per pack in both cases.
  * REGULAR store: taxable value ÷ (quantity + free). GST paid is input tax credit, not cost.
  * COMPOSITION or UNREGISTERED store (added 2026-12-26): line total including GST and cess
    ÷ (quantity + free). The store can't claim that GST back, so it is part of the cost (AS-2).
    Only invoices posted after this change use the new rule; older batches keep their cost.
* **Change to Phase 5:** buying a batch number again at a different rate now merges the batch cost
  (weighted average of what's left and what arrives) instead of refusing. Expiry and MRP must still
  match (`BATCH_MISMATCH`). Each movement records the cost it arrived at.
* **Locking for payments and returns:**
  * Payments lock the allocated invoices in id order.
  * Returns lock the invoice and its lines and re-check the returnable quantity when posting.
* **Supplier ledger:**
  * It is insert-only, and the balance is computed: opening balance + credits − debits.
  * Organization level with access to every store shows the full account, starting from the
    supplier's opening balance. A store user sees their stores' entries, starting from zero.

## Database changes (V10)

| Table | Purpose |
|---|---|
| `purchase_orders`, `purchase_order_lines` | Optional orders. Status DRAFT, ORDERED, PARTIALLY_RECEIVED, RECEIVED, CLOSED or CANCELLED. Lines hold the ordered, free and received quantities and the expected rate. |
| `purchase_invoices` | Our number, the supplier's bill number and date, received date, due date, tax mode, all totals (gross, discount, taxable, CGST, SGST, IGST, cess, round-off, net), an optional bill total, and the paid and returned amounts. Paid ≤ net. Partial unique index on (supplier, upper(bill number)). |
| `purchase_invoice_lines` | Batch, mfg date, expiry, MRP, selling price, quantity, free, rate, discount %, the computed amounts, HSN, tax category, rates, cost per pack, the batch after posting, and the returned quantity (≤ quantity + free). |
| `purchase_returns`, `purchase_return_lines` | Debit notes against an invoice line and its batch, with amounts. |
| `supplier_payments`, `supplier_payment_allocations` | Mode, reference (required unless cash), amount, status (POSTED or CANCELLED), and allocations per invoice. |
| `supplier_ledger_entries` | Insert-only (trigger), with `seq`. Types INVOICE, RETURN, PAYMENT and PAYMENT_CANCELLED. Exactly one of debit or credit is set. |

**Permissions** (module PHARMACY, store level):

| Permission | Read-only |
|---|---|
| `PURCHASE_VIEW` | yes |
| `PURCHASE_ORDER_MANAGE` | no |
| `PURCHASE_INVOICE_MANAGE` | no |
| `PURCHASE_APPROVE` | no |
| `PURCHASE_RETURN_MANAGE` | no |
| `SUPPLIER_PAYMENT_MANAGE` | no |
| `SUPPLIER_LEDGER_VIEW` | yes |

**Grants:**

* Owner, Administrator and Store manager get all seven.
* Accountant gets view, payments and ledger.
* Billing operator gets none.

**Configuration keys:**

* `purchase.allow_self_approval` (default false).
* Number prefixes `purchase.order_prefix` (PO), `invoice_prefix` (PUR), `return_prefix` (PRT) and
  `payment_prefix` (PAY), numbered per store and financial year (for example `PUR/26-27/00001`).
* The existing keys `purchase.approval_required`, `purchase.free_quantity_enabled`,
  `purchase.return_window_days` and `gst.cess_enabled` are now in use.

V10 applied cleanly to `finsure_dev`.

## API contracts (`/api/v1`)

| Endpoint | Permission |
|---|---|
| `GET /purchase-orders?status&supplierId&q&open&storeId&page&size`, `GET /{id}` | `PURCHASE_VIEW` |
| `POST /purchase-orders`, `PUT /{id}` (draft), `POST /{id}/place`, `/close`, `/cancel` | `PURCHASE_ORDER_MANAGE` |
| `GET /purchase-invoices?status&supplierId&q&outstanding&storeId&page&size`, `GET /{id}` | `PURCHASE_VIEW` |
| `POST /purchase-invoices` (header store), `PUT /{id}` (draft), `POST /{id}/submit` | `PURCHASE_INVOICE_MANAGE` |
| `POST /purchase-invoices/{id}/approve`, `/reject` (with reason) | `PURCHASE_APPROVE` |
| `POST /purchase-invoices/{id}/cancel` (draft or pending) | invoice manage or approve |
| `GET /purchase-returns?status&supplierId&invoiceId&q&storeId&page&size`, `GET /{id}` | `PURCHASE_VIEW` |
| `POST /purchase-returns` (draft), `POST /{id}/post`, `/cancel` | `PURCHASE_RETURN_MANAGE` |
| `GET /supplier-payments?supplierId&status&q&storeId&page&size`, `GET /{id}` | `PURCHASE_VIEW` |
| `POST /supplier-payments` (posted at once), `POST /{id}/cancel` (with reason) | `SUPPLIER_PAYMENT_MANAGE` |
| `GET /suppliers/{id}/ledger?from&to` | `SUPPLIER_LEDGER_VIEW` |

Documents carry `actions` (edit, submit, approve, reject, cancel, close, needsApproval). Invoices also
carry `returnAllowed`, and each line has `returnableQuantity`.

**New error codes:**

* Invoices: `DUPLICATE_SUPPLIER_INVOICE`, `TOTAL_MISMATCH`, `FREE_QUANTITY_DISABLED`
* Returns: `RETURN_EXCEEDS_INVOICE`, `RETURN_WINDOW_PASSED`
* Payments: `REFERENCE_REQUIRED`, `ALLOCATION_EXCEEDS_PAYMENT`, `ALLOCATION_EXCEEDS_OUTSTANDING`
* Shared: `DUPLICATE_LINE`, plus the existing `BATCH_EXPIRED`, `PRICE_RULE`, `INVALID_STATUS`,
  `SELF_APPROVAL_NOT_ALLOWED`, `INSUFFICIENT_STOCK` and `BATCH_MISMATCH`

## Frontend screens

* **Navigation:** a **Purchases** entry (needs `PURCHASE_VIEW`) with tabs for Invoices, Orders,
  Returns and Payments.
* **Invoices list:** status filter, an "Unpaid only" filter, and outstanding amounts and due dates.
* **Enter invoice** (`/purchases/invoices/new`, also from an order with `?orderId=`):
  * supplier search, bill number, bill date and an optional bill total that is checked against the
    lines;
  * a line grid with product search, batch, expiry, MRP, quantity, free, rate and discount, showing
    live taxable, GST and cost per pack for each line;
  * live totals with round-off;
  * client checks that mirror the server, and server errors shown in the cell.
* **Invoice detail:**
  * supplier (links to the ledger), GST mode, purchase order link and the full trail;
  * lines with taxes and cost, and returned quantities;
  * totals and the returns made against it;
  * actions Submit, Approve, Reject, Cancel, **Return goods** and **Record payment**, each shown only
    when allowed.
* **Orders:** form with an estimate (the rate defaults to PTR); detail with Place, Close, Cancel and
  **Receive (enter invoice)**.
* **Return:** choose quantities per invoice line (showing what can still be returned and what is in
  stock), then Post or Cancel the draft debit note.
* **Payments:**
  * list and detail dialog, with cancellation and a reason;
  * the **Record payment** dialog shows outstanding and overdue invoices, offers "Allocate oldest
    first", and keeps any remainder as an advance.
* **Supplier ledger** (`/suppliers/:id/ledger`, also a **Ledger** button on the suppliers list):
  * opening, credit, debit and balance cards;
  * a date range;
  * entries with a running balance and links to the documents;
  * outstanding invoices with overdue amounts.

## Business rules

* **Invoices:**
  * The supplier must be active, and the bill date can't be in the future.
  * Each bill number is accepted once per supplier.
  * Batches need an expiry that hasn't passed, an mfg date ≤ today and ≤ expiry, and rate and
    selling price ≤ MRP.
  * The selling price defaults to the store price, capped at the MRP.
  * Products not sold loose need whole packs. Free quantity needs `purchase.free_quantity_enabled`.
  * A bill total that differs from the lines by more than ₹1 is refused.
  * Posted invoices are never edited or cancelled; goods go back through returns.
* **Orders:**
  * Only placed orders can be received.
  * Receipt adds each line's paid quantity to the order line.
  * An order with something received can only be closed, not cancelled. An order with an open
    invoice can't be cancelled.
* **Returns:**
  * Only from posted invoices of the same store, within `purchase.return_window_days` of receipt.
  * At most quantity + free − already returned, and the stock must still be there.
  * Returned goods are valued at the line's taxable value per pack (taxable ÷ (quantity + free)),
    plus the line's GST, rounded to the rupee. This is not the stock cost, because for composition
    and unregistered stores the cost already includes GST.
  * A posted return reduces stock, the invoice's outstanding amount and the payable.
* **Payments:**
  * The date can't be in the future, and a reference is required unless the payment is cash.
  * Allocations can't exceed the payment amount or any invoice's outstanding amount; whatever isn't
    allocated is an advance.
  * Cancelling releases the allocations and writes a reversing ledger entry.
* **Read-only mode:** reads keep working after the subscription ends, and writes are refused.

## Source files created

* **Migration:** `backend/src/main/resources/db/migration/V10__purchase.sql`
* **Backend:**
  * new: `com.finsure.pharmacy.purchase.*` (eight classes plus DTOs)
  * changed: `StockLedgerService` (cost merge on re-purchase), `InventorySupport` (generic numbering)
* **Frontend:**
  * `types/purchase.ts`, `api/purchase.ts`
  * `features/purchase/{purchaseRules.ts, PurchaseParts.tsx}`
  * pages: `pages/purchases/{PurchaseListPages, PurchaseInvoiceFormPage, PurchaseInvoiceDetailPage, PurchaseDocPages}.tsx`
  * changed: `AppRoutes`, `navigation`, `SuppliersPage` (Ledger button)
* **Tests:**
  * backend: `pharmacy/purchase/{PurchaseTestSupport, PurchaseInvoiceIT, PurchaseOrderAndReturnIT, SupplierPaymentIT, PurchaseMathTest}`
  * frontend: `features/purchase/purchaseRules.test.ts`, `pages/purchases/PaymentDialog.test.tsx`
  * e2e: `e2e/purchase.spec.ts`. Also `e2e/inventory.spec.ts` now waits for the Stock tab to load
    before checking its rows (a timing race showed up in this run).
* **Docs:** `docs/database.md` (purchase ER diagram), `docs/architecture.md` (purchase section),
  this report.

## Test results

| Suite | Before | After | Result |
|---|---|---|---|
| Backend (`./gradlew clean build`) | 147 | 158 | all pass |
| Frontend unit (Vitest) | 68 | 76 | all pass; `tsc` and `npm run build` clean |
| Playwright (JAR on 8081, preview on 4173, `finsure_dev` at V10) | 6 | 7 | all pass |

**Mandatory scenarios covered:**

* **14, purchase posting updates stock correctly:** batches, quantities including free, cost per pack,
  movements, supplier and payable.
* **16, returns reverse the correct stock and payable:** stock, returnable quantity, outstanding and
  ledger.
* **6, tenant isolation:** another tenant can't see invoices or the ledger or pay the supplier.
* **3, role limits:** a billing operator has no purchase access, and an accountant can pay but can't
  enter invoices.
* **Duplicate posting prevention:** posted invoices can't be re-submitted, and supplier bills are
  unique.
* **Read-only mode.**

## Known issues and notes

* **No journal entries yet.** Invoices, returns and payments don't post to accounts; the supplier
  ledger is a subsidiary ledger. Phase 8 adds the chart of accounts and journal posting.
* **Advances can't yet be allocated later.** An unallocated payment amount lowers the supplier's
  balance but can't be set against a later invoice. Cancel and re-record the payment to change its
  allocations.
* **Opening balances aren't tied to invoices.** A supplier's opening balance counts in the ledger, but
  payments can only be allocated to invoices entered in Finsure.
* **`gst.tax_calculation = INVOICE_LEVEL` isn't implemented.** Line-level calculation is always used.
* **No separate goods receipt step** (decided). Received quantities come from posted invoices.
* **Returns from a different store** than the one that received the goods aren't supported.
* **Composition-scheme stores** are taxed like regular ones for purchases. Input credit rules belong
  to Phase 8.

## Next phase

**Phase 7, sales and billing:**

* a fast POS with barcode scanning;
* FEFO batch allocation (`inventory.batch_selection`, `inventory.negative_stock_allowed`) through
  `StockLedgerService` (SALE);
* GST and discounts;
* payment methods and split payments;
* invoice printing (thermal and A4);
* sales returns and credit notes.

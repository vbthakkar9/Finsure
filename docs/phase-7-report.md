# Phase 7 Report: Sales and Billing

**Date:** 2026-12-03. **State:** implemented and verified, not committed (Phases 5 and 6 are also
still uncommitted).

## Business requirements

The counter is the most important module (spec §11.E):

* Fast, keyboard-friendly billing with medicine search and barcode scanning.
* Batch selection (FEFO by default, manual when authorised) with expiry and stock shown.
* MRP and selling price, discounts and GST.
* Customer selection, and payment by cash, UPI, card and credit, including split payments.
* Invoice printing on thermal and A4 paper.
* Sales returns and credit notes.

The business rules from §11.E and §16 are covered:

* stock availability is checked;
* expired medicine is never sold;
* GST is calculated accurately;
* invoice numbers are scoped to the store or GST registration;
* duplicate posting is prevented;
* stock is updated atomically;
* every action is audited.

Decided with the user:

* **Credit sales** come with an insert-only customer ledger and customer receipts allocated to bills,
  mirroring the supplier side.
* **Whole packs only.** Loose (strip-cutting) sales are postponed.
* **Scheduled drugs** need only a cashier "prescription seen" confirmation, stored on the bill.
* **Returns** are made against a bill. They are refunded in cash, UPI, card or by bank, or, for a
  customer, given as a credit note that reduces their balance.

## Architecture decisions

* **Package** `com.finsure.pharmacy.sales`:
  * `SalesQueryService`: counter search, FEFO allocation, settings, customer account
  * `invoice/SalesInvoiceService`, `returns/SalesReturnService`
  * `receipt/CustomerReceiptService`, `receipt/CustomerLedgerService`
  * `SalesMath`, `SalesSupport`, `SalesController`, `dto/SalesDtos`
* **One posting transaction per bill.** It runs the steps of spec §16, all or nothing:
  1. Check the store context and `SALES_CREATE`.
  2. Return the existing bill if the `clientRequestId` was already used.
  3. Check that each product is active and sold at the store.
  4. Check that each batch belongs to the store and product and is not expired.
  5. Check whole packs.
  6. Check FEFO: a later batch while an earlier one still has stock (counting this bill's other
     lines) needs `SALES_BATCH_OVERRIDE`, unless `inventory.batch_selection` is MANUAL. Such lines are
     flagged.
  7. Check the discount limit and the prescription confirmation.
  8. Calculate GST and the tenders.
  9. Check credit: a customer is required, `billing.credit_sales_enabled` must be on, the user needs
     `SALES_CREDIT`, and the limit is checked with the customer row locked.
  10. Assign the invoice number.
  11. Write the invoice, lines and tenders.
  12. Post SALE movements through `StockLedgerService`. Its balance and batch row locks make
      overselling impossible.
  13. Write a customer ledger debit for the credit part.
  14. Audit.
* **No double posting.** The counter sends a new `clientRequestId` per bill, unique per store. A
  retry or double click returns the bill already posted.
* **GST (`SalesMath`):**
  * Prices include GST by default (`billing.pricing_mode`). The taxable value is the line amount ×
    100 / (100 + rate). The tax is the remainder, so the parts always add up.
  * CGST is half the GST, rounded; SGST takes the rest.
  * IGST applies only to a customer with a GSTIN in another state. Otherwise the place of supply is
    the store.
  * Totals follow `billing.round_off_rule` (none, nearest ₹1, nearest ₹0.50, down to ₹1).
* **Invoice numbers:** `billing.invoice_prefix`/financial year/number, gap-free, per store or per GST
  registration (`billing.invoice_sequence_scope`), padded per `billing.invoice_number_padding`. For
  example `INV/26-27/000001`, which is 16 characters, the GST limit.
* **Returns** put stock back into the batch it was sold from (SALE_RETURN). The amount is the
  returned share of the line's total and taxable value, with the GST derived so it adds up exactly.
* **Counter settings** come from `GET /sales/settings`, so cashiers don't need CONFIG_VIEW:
  * pricing mode, round-off, maximum discount, tenders, credit setting, batch selection, print format;
  * the user's override permissions.
* **Seller details for printing:** the organization's legal name, the store's name, address, phone
  and drug licence, and the store's GSTIN.

## Database changes (V11)

| Table | Purpose |
|---|---|
| `sales_invoices` | Invoice number, date, `client_request_id` (unique per store), optional customer or walk-in name/mobile, customer GSTIN, place of supply, tax mode, pricing mode, prescription flag, all totals. Settlement: paid (non-credit), credit, received, credited (credit notes) and returned. CHECKs: paid + credit = net; received + credited ≤ credit; credit needs a customer. |
| `sales_invoice_lines` | Product, batch, quantity, MRP, price (≤ MRP), discount, taxable value, HSN, rates, tax amounts, line total, batch cost at sale, schedule, manual-batch flag, returned quantity (≤ sold). |
| `sales_invoice_payments` | Tender mode (CASH, UPI, CARD, BANK_TRANSFER, CREDIT), amount, reference. |
| `sales_returns`, `sales_return_lines` | Credit notes (`CN/FY/number`): refund mode, reference, reason and amounts, linked to the bill line and batch. |
| `customer_receipts`, `customer_receipt_allocations` | Payments received (reference required unless cash), allocated to credit bills. Status POSTED or CANCELLED. |
| `customer_ledger_entries` | Insert-only (trigger). Types INVOICE (debit), CREDIT_NOTE, RECEIPT (credit) and RECEIPT_CANCELLED (debit). One entry per document. |

**Permissions** (module PHARMACY, store level):

| Permission | Read-only |
|---|---|
| `SALES_VIEW` | yes |
| `SALES_CREATE` | no |
| `SALES_DISCOUNT_OVERRIDE` | no |
| `SALES_BATCH_OVERRIDE` | no |
| `SALES_CREDIT` | no |
| `SALES_RETURN` | no |
| `CUSTOMER_RECEIPT_MANAGE` | no |
| `CUSTOMER_LEDGER_VIEW` | yes |

**Grants:**

* Owner, Administrator and Store manager get all eight.
* Billing operator gets view, bill, credit, receipts and ledger.
* Accountant gets view, ledger and receipts.

**Configuration:**

* New keys:
  * `billing.return_window_days` (default 30)
  * `billing.credit_note_prefix` (CN)
  * `billing.receipt_prefix` (RCT)
* Existing billing keys now in use:
  * `invoice_prefix`, `invoice_sequence_scope`, `invoice_number_padding`
  * `print_format`, `pricing_mode`, `max_discount_percent`, `round_off_rule`
  * `payment_methods`, `credit_sales_enabled`
* Also now in use: `inventory.batch_selection`.

V11 applied cleanly to `finsure_dev`.

## API contracts (`/api/v1`)

| Endpoint | Permission |
|---|---|
| `GET /sales/settings`, `GET /sales/products?q&size` (an exact barcode comes first), `GET /sales/allocate?productId&quantity`, `GET /sales/products/{id}/batches`, `GET /sales/customers/{id}/account` | `SALES_CREATE` in the header store |
| `POST /sales-invoices` (idempotent on `clientRequestId`) | `SALES_CREATE` (+ overrides and credit as needed) |
| `GET /sales-invoices?q&from&to&customerId&mode&credit&storeId&page&size`, `GET /{id}` | `SALES_VIEW` |
| `POST /sales-returns` (posted at once), `GET /sales-returns?q&invoiceId`, `GET /{id}` | `SALES_RETURN` / `SALES_VIEW` |
| `POST /customer-receipts`, `POST /{id}/cancel`, `GET /customer-receipts` | `CUSTOMER_RECEIPT_MANAGE` / `SALES_VIEW` |
| `GET /customers/{id}/ledger?from&to` | `CUSTOMER_LEDGER_VIEW` |

**New error codes:**

* `NOT_SOLD_HERE`, `PRESCRIPTION_REQUIRED`, `MANUAL_BATCH_NOT_ALLOWED`, `DISCOUNT_NOT_ALLOWED`
* `PAYMENT_METHOD_DISABLED`, `PAYMENT_MISMATCH`
* `CUSTOMER_REQUIRED`, `CREDIT_DISABLED`, `CREDIT_LIMIT_EXCEEDED`
* Also used here: `RETURN_EXCEEDS_INVOICE`, `RETURN_WINDOW_PASSED`, `BATCH_EXPIRED`,
  `INSUFFICIENT_STOCK`, `QUANTITY_NOT_WHOLE`, `REFERENCE_REQUIRED`, `ALLOCATION_EXCEEDS_*`

## Frontend screens

* **Billing** (`/pos`, needs `SALES_CREATE`, store level only):
  * **Search box,** focused on load (F2):
    * suggestions show stock, MRP, next expiry and Rx and "not sold here" flags;
    * arrow keys and Enter pick a suggestion;
    * a scanned barcode followed by Enter is looked up at once.
  * **Quantities:** each scan adds one. The server allocates batches by FEFO and splits lines across
    batches when needed. Fast repeated scans add up correctly.
  * **Item grid:** batch chip with expiry (changeable only with the override or MANUAL mode),
    quantity, discount (flagged above the limit), amount, remove.
  * **Customer** (F4): search, or a walk-in name and mobile. The customer's balance and available
    credit are shown.
  * **Prescription tick** when the bill has Rx items.
  * **Totals:** gross, discount, taxable, GST included, round-off, to pay.
  * **Payment** (F9):
    * a single tender follows the bill amount;
    * "Split payment" adds a row for the remainder;
    * UPI, card and bank need a reference;
    * the cash-received field shows the change.
  * **Save** (F10 or Ctrl+Enter): a dialog shows the bill number, amount and change, with Print (P),
    Open and New bill (N).
* **Sales** (`/sales`), with tabs for Invoices, Returns and Receipts:
  * **Bills:** date range and payment filter, including "Credit unpaid".
  * **Bill detail:** customer (links to the ledger), GST mode, tenders, credit status, lines with
    batch and expiry, totals, credit notes, and actions Print, Return items and Receive payment.
  * **Return items:** take-back quantities per line, refund mode (credit note only for a customer),
    reason, confirmation.
  * **Receipts:** list, detail with cancellation, and the **Receive payment** dialog with "Allocate
    oldest first".
* **Print view** (`/sales/invoices/:id/print`):
  * Formats: thermal 58 mm, thermal 80 mm, A5 or A4. The store's `billing.print_format` is the
    default, and it can be switched before printing.
  * Contents: seller block (legal name, store, address, GSTIN, drug licence), items with batch and
    expiry, HSN or GST tax summary, tenders.
  * The Print button uses `@media print` CSS that hides the app around the bill.
* **Customer ledger** (`/customers/:id/ledger`, also a **Ledger** button on the customers list):
  opening balance, debits, credits and balance; entries with a running balance; unpaid and overdue
  bills (due after the customer's credit days).
* **Navigation:** **Billing** (needs `SALES_CREATE`) and **Sales** (needs `SALES_VIEW`).

## Business rules

* **Never sold:** expired batches, inactive products, products switched off for the store, or more
  than the stock.
* **FEFO** unless the user may choose batches, or the store is in MANUAL mode.
* **Price** is the batch selling price, at most the batch MRP.
* **Discounts** above `billing.max_discount_percent` need `SALES_DISCOUNT_OVERRIDE`.
* **Tenders** must be enabled for the store and add up exactly to the bill.
* **Credit:**
  * needs a customer, the setting on, and the permission;
  * the customer's balance plus the new credit must stay within the credit limit (a limit of 0
    allows no credit).
* **Returns:**
  * only within `billing.return_window_days`, only at the store that sold the goods;
  * at most the quantity sold minus what was already returned.
  * A credit note credits the customer's account. It first settles the bill's unpaid credit; any
    remainder is an advance.
* **Bills are never edited or deleted.** Receipts are cancelled with a reversing ledger entry.
* **Read-only mode:** after the subscription ends, reads work and billing is refused.

## Source files created

* **Migration:** `backend/src/main/resources/db/migration/V11__sales.sql`
* **Backend:** `com.finsure.pharmacy.sales.*` (nine classes plus DTOs)
* **Frontend:**
  * `types/sales.ts`, `api/sales.ts`, `features/sales/posCart.ts`
  * pages: `pages/sales/{PosPage, SalesListPages, SalesInvoicePages}.tsx`
  * changed: `AppRoutes`, `navigation`, `CustomersPage` (Ledger button)
* **Tests:**
  * backend: `pharmacy/sales/{SalesTestSupport, SalesInvoiceIT, SalesReturnAndReceiptIT, SalesMathTest}`
  * frontend: `features/sales/posCart.test.ts`, `pages/sales/PosPage.test.tsx` (POS flow and print
    formats)
  * e2e: `e2e/sales.spec.ts`
* **Docs:** `docs/database.md` (sales ER diagram), `docs/architecture.md` (sales section), this report.

## Test results

| Suite | Before | After | Result |
|---|---|---|---|
| Backend (`./gradlew clean build`) | 158 | 172 | all pass |
| Frontend unit (Vitest) | 76 | 85 | all pass; `tsc` and `npm run build` clean |
| Playwright (JAR on 8081, preview on 4173, `finsure_dev` at V11) | 7 | 8 | all pass |

**Mandatory scenarios covered:**

* **11, expired stock can't be sold.**
* **12, negative stock is refused.**
* **13, concurrent billing can't oversell:** six parallel bills for the last three packs give exactly
  three bills, and the batch ends at 0.
* **16, returns reverse stock and money:** stock goes back to the batch; refunds and credit notes
  reduce what the customer owes.
* **6, tenant isolation.**
* **3, role limits:** a billing operator can't give high discounts, choose batches or take returns;
  an accountant can't bill.
* **Duplicate posting** (same `clientRequestId`).
* **Read-only mode.**

## Known issues and notes

* **No journal entries yet.** Sales, returns and receipts post to accounts in Phase 8.
* **`inventory.negative_stock_allowed` is not honoured.** Stock is held per batch, and a batch can't go
  below zero, so overselling is always refused. Enabling it would need a batch-less sale path.
* **Bills can't be cancelled.** A wrong bill is corrected with a full return (credit note).
* **No loose (unit) sales** (decided). No hold or resume of bills, no customer-specific prices, no
  loyalty points.
* **A manually chosen batch is reset if the quantity changes:** changing that product's quantity
  re-allocates by FEFO.
* **Printing uses the browser's print dialog** (no direct printer integration). The print view opens
  in a new tab.
* **Duplicate invoice numbers are possible in one case:** stores sharing a GSTIN with the scope set to
  STORE get separate series. Give each store its own `billing.invoice_prefix`, or use the
  GST_REGISTRATION scope.

## Next phase

**Phase 8, accounting and GST:**

* chart of accounts;
* journal entries generated from purchases, sales, returns, receipts and payments;
* general ledger, trial balance, profit and loss, balance sheet;
* GST reports (GSTR-1 from sales lines, GSTR-3B summary).

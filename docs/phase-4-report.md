# Phase 4 Report: Pharmacy Master Data

**Date:** 2026-11-30. **State:** implemented and verified, not committed.

## Business requirements

The pharmacy needs the master data that purchase, inventory and billing will use:

* A **product catalogue** shared by all stores of the organization, with generic name, brand,
  manufacturer, composition, category, product type, dosage form, strength, pack size, HSN, GST
  category, MRP, purchase price, selling price, PTR/PTS, schedule and prescription requirement.
* **Product categories** (two levels), **manufacturers** and **units**.
* **GST configuration:** editable tax categories per organization, with the CGST/SGST/IGST split
  derived from the rate.
* **Barcode management:** manufacturer barcodes, in-store barcodes, a primary barcode, and lookup
  by barcode.
* **Store-level overrides:** selling price, stock levels, shelf location and availability per store.
* **Customers** and **suppliers** as master data.
* Product history and duplicate detection.

Decided with the user:

* **One catalogue per organization.** There is no platform medicine list.
* **No import or bulk update yet.** Products are entered manually.
* **Tax categories are seeded and editable** per organization.
* **Customers and suppliers are master data only.** Ledgers, outstanding balances, sales and
  purchase history, and customer-specific pricing come with phases 6–8.

## Architecture decisions

* **Packages.** New packages `com.finsure.pharmacy.catalog`, `.product`, `.customer`,
  `.supplier` and `.common`. They depend only on the platform packages: authorization,
  configuration, audit, store and number sequences.
* **Provisioning.** Every new organization gets default units and GST categories:
  * `OrganizationService.createInternal` publishes `OrganizationCreatedEvent` inside its
    transaction.
  * The pharmacy listener calls the database function `provision_pharmacy_master_data`.
  * The same function provisioned existing organizations in V8, so the defaults exist in one
    place.
* **Context.** The organization and tenant always come from the validated header context.
  * In a store context (`X-Store-Id`), lists and details carry that store's effective price and
    whether the product is sellable there.
  * An id of another organization returns 404.
* **Locking.** Optimistic locking (`version`) applies on every update.
  * A product row is locked (`SELECT … FOR UPDATE`) while its MRP, barcodes or store prices
    change.
  * This keeps the rule "store price ≤ MRP" safe when two users edit at the same time.
* **History.** Every change is audited with before and after values, and product history is read
  from `audit_logs`. There is no separate history table.
* **Field errors.** `BusinessException` can now name the request field it concerns. The frontend
  helper `applyServerErrors` shows these messages next to the input.
* **Server-side tables.** `ServerDataTable` handles large lists: the server searches, filters and
  pages.

## Database changes (V8)

| Table | Purpose |
|---|---|
| `units` | Units of measure per organization. Seeded: TAB, CAP, STRIP, BOX, BTL, VIAL, AMP, TUBE, SACHET, PCS, ML, GM, KIT. |
| `tax_categories` | GST categories. `tax_type` is TAXABLE, NIL_RATED, EXEMPT or NON_GST; `gst_rate` and `cess_rate` are allowed only when TAXABLE. Seeded: GST 0% (nil rated), GST 5%, GST 18%, Exempt. |
| `product_categories` | Two-level tree; the name is unique per parent. |
| `manufacturers` | The name is unique per organization (case-insensitive). |
| `products` | The shared catalogue. Prices are per pack. CHECKs: selling price ≤ MRP; schedules H, H1, X and NARCOTIC require a prescription; HSN has 4, 6 or 8 digits. |
| `product_barcodes` | Unique per organization; at most one primary barcode per product. |
| `store_product_settings` | One row per store and product: selling price, minimum stock, reorder level and quantity (in packs), active flag, shelf. A NULL value means the catalogue value applies. |
| `customers` | RETAIL, BUSINESS or INSTITUTION. Mobile and GSTIN are each unique per organization. Credit limit, credit days and opening balance (receivable). |
| `suppliers` | GSTIN is unique per organization; the PAN equals the PAN in the GSTIN. Credit days and opening balance (payable). |

Every table carries `tenant_id` and `organization_id`, and references use composite foreign keys
on `(id, organization_id)`.

V8 also adds:

* **Permissions** (module PHARMACY):
  * store level: `PRODUCT_VIEW`, `CUSTOMER_VIEW` and `SUPPLIER_VIEW` (read-only), plus
    `PRODUCT_PRICE_MANAGE` and `CUSTOMER_MANAGE`;
  * organization level: `PRODUCT_MANAGE` and `SUPPLIER_MANAGE`.
* **Grants:**
  * Owner and Administrator: all of these permissions.
  * Accountant: the three VIEW permissions.
  * Store manager: view all three, set store prices, manage customers.
  * Billing operator: view products and customers, manage customers.
* **Configuration keys:** `product.code_prefix`, `customer.code_prefix`, `supplier.code_prefix`
  and `gst.hsn_min_digits`.

V8 applied cleanly to the existing `finsure_dev` database; no reset was needed.

## API contracts (`/api/v1`)

| Endpoint | Permission |
|---|---|
| `GET /units`, `POST /units`, `PUT /units/{id}` | `PRODUCT_VIEW` / `PRODUCT_MANAGE` |
| `GET/POST /tax-categories`, `PUT /tax-categories/{id}` (the response includes `cgstRate`, `sgstRate` and `igstRate`) | same |
| `GET/POST /product-categories`, `PUT /product-categories/{id}` | same |
| `GET /manufacturers?q&status&page&size`, `POST`, `PUT /{id}` | same |
| `GET /products?q&categoryId&manufacturerId&schedule&status&page&size` (`q` matches name, generic name, code or an exact barcode; a category also matches its sub-categories) | `PRODUCT_VIEW` |
| `GET /products/{id}`, `GET /products/lookup?barcode=`, `GET /products/similar?name=&excludeId=`, `GET /products/{id}/history` | `PRODUCT_VIEW` |
| `POST /products` (optional `barcode`), `PUT /products/{id}` | `PRODUCT_MANAGE` |
| `POST /products/{id}/barcodes`, `POST …/barcodes/generate`, `POST …/barcodes/{bid}/make-primary`, `DELETE …/barcodes/{bid}` | `PRODUCT_MANAGE` |
| `GET /products/{id}/store-settings` (accessible stores, each with `canManage`) | `PRODUCT_VIEW` |
| `PUT /products/{id}/store-settings/{storeId}`, `DELETE …/{storeId}` (back to catalogue values) | `PRODUCT_PRICE_MANAGE` at that store |
| `GET /customers?q&type&status&page&size`, `GET /{id}`, `POST`, `PUT /{id}` | `CUSTOMER_VIEW` / `CUSTOMER_MANAGE` |
| `GET /suppliers?q&status&page&size`, `GET /{id}`, `POST`, `PUT /{id}` | `SUPPLIER_VIEW` / `SUPPLIER_MANAGE` |

**New error codes:**

* `PRICE_RULE`, `MRP_BELOW_STORE_PRICE`, `HSN_TOO_SHORT`
* `DUPLICATE_PRODUCT`, `DUPLICATE_CODE`, `DUPLICATE_NAME`, `DUPLICATE_BARCODE`, `DUPLICATE_MOBILE`,
  `DUPLICATE_GSTIN`
* `INVALID_BARCODE`, `INVALID_REFERENCE`, `INACTIVE_REFERENCE`, `IN_USE`, `CATEGORY_DEPTH`
* `TAX_RATE_NOT_ALLOWED`, `TAX_RATE_REQUIRED`, `PAN_GSTIN_MISMATCH`, `INVALID_PAN`

Errors about one field carry `fieldErrors[0].field`.

## Frontend screens

* **Products** (`/products`):
  * a server-paged table with search by name, generic name, code or barcode;
  * filters for category, manufacturer, schedule and status;
  * at a store, the store's price, marked `*` when overridden, and "Not sold here" when the store
    doesn't sell the product.
* **Add / edit product** (`/products/new`, `/products/:id/edit`):
  * sections for identity, classification (with a searchable manufacturer field), pack and
    units, GST, prices and regulation;
  * a similar-products warning, client rules that mirror the server, and server field errors
    shown at the field.
* **Product detail** (`/products/:id`), with four tabs:
  * **Details**;
  * **Barcodes**: add with a check-digit check, generate an in-store EAN-13, make primary, remove;
  * **Store prices**: an edit dialog only for stores where the user may manage prices, and a
    "Use catalogue values" reset;
  * **History**: who changed which field, and when.
* **Product setup** (`/products/setup`): tabs for categories, manufacturers, units and GST
  categories, each with an add/edit dialog and a status field.
* **Customers** and **Suppliers**: server-paged tables with add/edit dialogs (contact, GSTIN,
  licence, address, credit terms, opening balance).
* **Navigation:** Products, Customers and Suppliers, shown according to permissions. Every action
  button is hidden when the user lacks the permission behind it.

## Business rules

* **Prices** (per pack):
  * selling price, PTR and every store price ≤ MRP;
  * PTS ≤ PTR;
  * lowering the MRP below a store's price is refused.
* **Prescriptions:** schedules H, H1, X and NARCOTIC always require a prescription.
* **HSN:** required, with at least `gst.hsn_min_digits` digits.
* **Duplicates:** the same name, strength, manufacturer and units per pack is the same product
  (409).
* **Barcodes:**
  * unique per organization;
  * EAN-8, UPC-A and EAN-13 need a valid GS1 check digit;
  * the first barcode becomes primary, and removing the primary promotes the oldest remaining one;
  * generated barcodes are EAN-13 numbers starting with prefix 2 (the in-store range).
* **Codes:** automatic per organization with the configured prefix (e.g. PRD00001), or entered
  by hand and unique.
* **Masters in use:** a master used by an active product can't be deactivated, and an inactive
  master can't be chosen. A product keeps a reference that was deactivated later.
* **Customers and suppliers:**
  * GSTIN validated with its check digit;
  * the state follows the GSTIN;
  * duplicate mobile or GSTIN refused;
  * supplier credit days default to `purchase.default_credit_days`.

## Source files created

* **Migration:** `backend/src/main/resources/db/migration/V8__pharmacy_master_data.sql`
* **Backend, `com.finsure.pharmacy`:**
  * `common/`: `MasterDataSupport`, `OrganizationOwnedEntity`, `PartyEntity`, `PartyRules`
  * `catalog/`: `CatalogService`, `CatalogController`, `PharmacyProvisioning`, `dto/CatalogDtos`, entities `MeasurementUnit`, `TaxCategory`, `ProductCategory`, `Manufacturer` and their repositories
  * `product/`: `ProductService`, `ProductBarcodeService`, `StoreProductService`, `ProductPriceRules`, `ProductController`, `dto/ProductDtos`, entities `Product`, `ProductBarcode`, `StoreProductSetting` and their repositories
  * `customer/` and `supplier/`: entity, repository, DTOs, service and controller each
* **Other backend changes:**
  * `common/validation/Barcodes` (new)
  * `organization/OrganizationCreatedEvent` (new)
  * `BusinessException` and `GlobalExceptionHandler` (field errors)
  * `OrganizationService` (publishes the event)
* **Frontend:**
  * pages: `pages/products/{ProductsPage, ProductFormPage, ProductDetailPage, ProductSetupPage}`, `pages/customers/CustomersPage`, `pages/suppliers/SuppliersPage`
  * features: `features/pharmacy/{BarcodesPanel, StorePricesPanel, ProductHistoryPanel, PartyFormFields}`
  * shared: `components/tables/ServerDataTable`, `api/formErrors`, `validations/pharmacy`, `utils/barcode`, `test/signedIn`
  * additions to `api/endpoints`, `types/api`, `navigation` and `AppRoutes`
* **Tests:**
  * backend: `pharmacy/{PharmacyTestSupport, CatalogSetupIT, ProductIT, BarcodeIT, StoreProductPricingIT, CustomerSupplierIT, PharmacyAccessIT}`, `product/ProductPriceRulesTest`, `common/validation/BarcodesTest`
  * frontend: `validations/pharmacy.test.ts`, `ServerDataTable.test.tsx`, `ProductFormPage.test.tsx`, `StorePricesPanel.test.tsx`, `CustomerDialog.test.tsx`
  * e2e: `e2e/pharmacy-master-data.spec.ts`

## Test results

| Suite | Before | After | Result |
|---|---|---|---|
| Backend (`./gradlew clean build`, PostgreSQL `finsure_test`) | 95 | 124 | all pass |
| Frontend unit (Vitest) | 40 | 56 | all pass; `tsc` and `npm run build` clean |
| Playwright (JAR on 8081, preview on 4173, `finsure_dev` migrated to V8) | 4 | 5 | all pass |

**Mandatory scenarios covered:**

* **7, store-specific pricing:** one product, a different price per store, an override limited to
  the user's own store.
* **8, shared product master:** both stores see the same product.
* **6, tenant isolation:** another tenant's products, units and history are invisible or refused.
* **3, unauthorized stores:** a billing operator can't open another store or change prices.
* **4, immediate permission effect:** disabling the module removes access at once.
* **5 and 22, unauthorized and unauthenticated requests:** refused.
* **Read-only mode:** after the subscription ends, reads work and writes are refused.

## Known issues and notes

* **No import or bulk update yet** (postponed by decision). `import_jobs` and `export_jobs` remain
  unused.
* **No date-effective tax rates.** A tax category's rate change applies to future documents.
  Invoices (Phase 7) must store the rate they were posted with.
* **Store settings have no own list screen.** Minimum stock and reorder levels are set per product
  on the product page. Inventory (Phase 5) will use them for alerts.
* **Customers and suppliers are not used by any document yet.** Opening balances are stored and
  will be posted when accounting arrives (Phase 8).
* **Code prefixes and numbering.** Changing a code prefix keeps the running number (PRD00001 is
  followed by MED00002).
* **Manufacturer filter.** The filter on the product list shows the first 100 manufacturers. The
  manufacturer field in the product form searches the server.

## Next phase

**Phase 5, inventory:**

* batches with expiry
* stock balance per store and an insert-only stock ledger
* stock movements and adjustments (with the approval setting)
* expiry alerts using `inventory.expiry_alert_days`
* stock valuation (`inventory.valuation_method`)

The store is the stock location, and reorder levels come from `store_product_settings`.

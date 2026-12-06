# Product import from Excel

The Products page has an **Import** button for users with `PRODUCT_MANAGE`. It creates many catalogue products at once from an Excel workbook (`.xlsx`).

## How it works
1. **Download template** in the import dialog. The workbook has two sheets:
   - **Products**: the headers, with required columns marked `*`, and one example row.
   - **Lists**: the organization's active units, tax categories, manufacturers and categories, plus the allowed product types, dosage forms and schedules.
2. Fill in one product per row and upload the file. The upload first runs a **preview**: every row is checked with the same rules as the product form, and nothing is saved.
3. If any row has a problem, the dialog lists each one with its Excel row number, column and message. The import stays disabled until the file is fixed and uploaded again.
4. When every row is valid, **Import N products** creates all of them in one transaction. Import is **all or nothing**: if a row fails at that point (for example, someone added the same product in the meantime), nothing is created and the problems are shown.

Only new products are created. A row whose code already exists is an error, and existing products are never updated.

## Columns
Headers are matched by name, ignoring case, spaces and `*`, so the column order doesn't matter. Unknown columns are ignored. Blank rows are skipped.

| Column | Required | Notes |
|---|---|---|
| Code | | Empty means the next code from the product sequence |
| Name | yes | |
| Generic name, Composition, Strength | | |
| Manufacturer | | Name or short name of an existing manufacturer |
| Category | | Name of an existing category; use `Parent > Child` when the name is ambiguous |
| Product type | yes | MEDICINE, OTC, SURGICAL, COSMETIC, NUTRITION, AYURVEDIC, HOMEOPATHIC, DEVICE, GENERAL |
| Dosage form | | TABLET, CAPSULE, SYRUP, … (see the Lists sheet) |
| Pack unit, Base unit | yes | Unit code or name, e.g. STRIP, TAB |
| Units per pack | yes | Whole number |
| Allow loose sale, Prescription required | | Yes/No (also Y/N, True/False, 1/0); empty means No |
| HSN code | yes | 4, 6 or 8 digits; a numeric cell is fine |
| Tax category | yes | Code or name, e.g. GST5 |
| MRP, Selling price | yes | Per pack; the selling price may not exceed the MRP |
| Purchase price, PTR, PTS | | |
| Schedule | | NONE (default), G, H, H1, X, NARCOTIC (or NDPS) |
| Barcode | | Must be unused; EAN/UPC codes need a valid check digit |

Units, tax categories, manufacturers and categories must already exist. Add them in **Product setup** first. An unknown name is reported as a row error.

## Limits
- One `.xlsx` file of at most 5 MB, read from its first sheet.
- At most 1,000 product rows per file. Split larger catalogues into several files.

## API
- `GET /api/v1/products/import/template` returns the template workbook.
- `POST /api/v1/products/import?dryRun=true|false` takes a multipart `file` and returns `{ totalRows, validRows, createdCount, imported, errors: [{ row, column, message }] }`.
  - Both endpoints require `PRODUCT_MANAGE`.
  - A successful import writes one `PRODUCTS_IMPORTED` audit record, plus `PRODUCT_CREATED` for each product.

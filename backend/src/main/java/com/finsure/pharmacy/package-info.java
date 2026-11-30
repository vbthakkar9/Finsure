/**
 * Pharmacy module. Phase 4 provides the master data shared by all stores of an organization:
 * {@code catalog} (units, GST tax categories, product categories, manufacturers),
 * {@code product} (catalogue, barcodes, store-level overrides, history), {@code customer} and
 * {@code supplier}. Inventory, purchase, sales and accounting follow in later phases. Each
 * feature lives in its own sub-package and depends only on the common platform packages
 * ({@code authorization}, {@code configuration}, {@code audit}, {@code store}, ...). Every
 * permission of the module has module code PHARMACY, so switching the module off removes access.
 */
package com.finsure.pharmacy;

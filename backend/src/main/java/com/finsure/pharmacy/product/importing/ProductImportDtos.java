package com.finsure.pharmacy.product.importing;

import java.util.List;

public final class ProductImportDtos {

    private ProductImportDtos() {
    }

    /**
     * Outcome of a preview (dry run) or an import. The import is all or nothing: products are
     * created ({@code imported}) only when no row has an error.
     */
    public record ImportResult(int totalRows, int validRows, int createdCount, boolean imported,
                               List<RowError> errors) {
    }

    /** A problem in one row (Excel row number, header row = 1) and column of the sheet. */
    public record RowError(int row, String column, String message) {
    }
}

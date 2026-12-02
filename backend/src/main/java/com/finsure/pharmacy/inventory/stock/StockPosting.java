package com.finsure.pharmacy.inventory.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One business transaction's stock changes (a document, later an invoice). All lines are applied
 * in one database transaction by {@link StockLedgerService#post}.
 */
public record StockPosting(UUID tenantId, UUID organizationId, UUID userId, String referenceType, UUID referenceId,
                           String referenceNo, LocalDate today, List<Line> lines) {

    /**
     * A change of one batch at one store. Exactly one of {@code batchId} and {@code newBatch} is
     * set. Either {@code quantity} (signed, packs) or {@code countedQuantity} is set; a counted
     * quantity posts the difference to the batch's current quantity as COUNT_GAIN or COUNT_LOSS.
     */
    public record Line(UUID storeId, UUID batchId, NewBatch newBatch, BigDecimal quantity, BigDecimal countedQuantity,
                       MovementType type, UUID referenceLineId, String reason) {

        public static Line change(UUID storeId, UUID batchId, BigDecimal quantity, MovementType type,
                                  UUID referenceLineId, String reason) {
            return new Line(storeId, batchId, null, quantity, null, type, referenceLineId, reason);
        }

        public static Line receive(UUID storeId, NewBatch batch, BigDecimal quantity, MovementType type,
                                   UUID referenceLineId, String reason) {
            return new Line(storeId, null, batch, quantity, null, type, referenceLineId, reason);
        }

        public static Line count(UUID storeId, UUID batchId, BigDecimal counted, UUID referenceLineId, String reason) {
            return new Line(storeId, batchId, null, null, counted, null, referenceLineId, reason);
        }
    }

    /** A batch to create, or to match by number at the store (expiry, MRP and cost must agree). */
    public record NewBatch(UUID productId, String batchNo, LocalDate mfgDate, LocalDate expiryDate, BigDecimal mrp,
                           BigDecimal costPrice, BigDecimal sellingPrice, UUID supplierId) {
    }

    /** A written movement with the balances after it. */
    public record Movement(UUID id, UUID storeId, UUID productId, UUID batchId, MovementType type, BigDecimal quantity,
                           BigDecimal batchBalanceAfter, BigDecimal productBalanceAfter) {
    }
}

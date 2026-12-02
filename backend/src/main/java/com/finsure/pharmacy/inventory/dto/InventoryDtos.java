package com.finsure.pharmacy.inventory.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class InventoryDtos {

    private InventoryDtos() {
    }

    public static final String DOC_TYPES = "^(OPENING|ADJUSTMENT|WRITE_OFF|COUNT|TRANSFER)$";
    public static final String REASONS = "^$|^(DAMAGED|EXPIRED|LOST|FOUND|CORRECTION|OTHER)$";
    public static final String BATCH_NO = "^$|^[A-Za-z0-9/._-]{1,30}$";

    // ---- Documents: requests --------------------------------------------------

    public record DocumentRequest(
            @NotBlank @Pattern(regexp = DOC_TYPES) String docType,
            UUID targetStoreId,
            @Size(max = 500) String reason,
            @Size(max = 1000) String remarks,
            UUID countCategoryId,
            @Valid @Size(max = 500) List<LineRequest> lines,
            Long version) {
    }

    public record LineRequest(
            @NotNull UUID productId,
            UUID batchId,
            @Pattern(regexp = BATCH_NO) String batchNo,
            LocalDate mfgDate,
            LocalDate expiryDate,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal mrp,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal costPrice,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal sellingPrice,
            UUID supplierId,
            @Digits(integer = 15, fraction = 3) BigDecimal quantity,
            @Pattern(regexp = REASONS) String reasonCode,
            @Size(max = 500) String remarks) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    public record RejectRequest(@NotNull Long version, @NotBlank @Size(max = 500) String reason) {
    }

    public record CountEntry(@NotNull UUID lineId,
                             @DecimalMin("0") @Digits(integer = 15, fraction = 3) BigDecimal countedQuantity) {
    }

    public record CountEntryRequest(@NotNull Long version, @NotNull @Valid @Size(max = 5000) List<CountEntry> lines) {
    }

    // ---- Documents: responses -------------------------------------------------

    public record DocumentListItem(UUID id, String docType, String docNo, LocalDate docDate, String status,
                                   UUID storeId, String storeName, UUID targetStoreId, String targetStoreName,
                                   int lineCount, String reason, String createdByName, Instant createdAt,
                                   Instant postedAt) {
    }

    public record DocumentDto(UUID id, String docType, String docNo, LocalDate docDate, String status,
                              UUID storeId, String storeName, UUID targetStoreId, String targetStoreName,
                              String reason, String remarks, UUID countCategoryId, String countCategoryName,
                              UUID createdBy, String createdByName, Instant createdAt,
                              String submittedByName, Instant submittedAt, String approvedByName, Instant approvedAt,
                              String rejectedByName, Instant rejectedAt, String rejectionReason,
                              String postedByName, Instant postedAt, String cancelledByName, Instant cancelledAt,
                              List<LineDto> lines, Actions actions, Long version) {
    }

    public record LineDto(UUID id, int lineNo, UUID productId, String productCode, String productName, String strength,
                          String packUnitCode, boolean allowLooseSale, UUID batchId, String batchNo,
                          LocalDate mfgDate, LocalDate expiryDate, BigDecimal mrp, BigDecimal costPrice,
                          BigDecimal sellingPrice, UUID supplierId, String supplierName, BigDecimal quantity,
                          BigDecimal systemQuantity, BigDecimal countedQuantity, BigDecimal currentQuantity,
                          String reasonCode, String remarks) {
    }

    /** What the current user may do with the document now. */
    public record Actions(boolean edit, boolean submit, boolean approve, boolean reject, boolean cancel,
                          boolean needsApproval) {
    }

    // ---- Stock views ------------------------------------------------------------

    public record StockItem(UUID storeId, String storeName, UUID productId, String productCode, String productName,
                            String strength, String packUnitCode, BigDecimal quantity, BigDecimal saleableQuantity,
                            BigDecimal expiredQuantity, int batchCount, LocalDate nearestExpiry, BigDecimal minStock,
                            BigDecimal reorderLevel, boolean lowStock, BigDecimal avgCost, BigDecimal value) {
    }

    public record BatchDto(UUID id, UUID storeId, String storeName, UUID productId, String productCode,
                           String productName, String batchNo, LocalDate mfgDate,
                           LocalDate expiryDate, BigDecimal mrp, BigDecimal costPrice, BigDecimal sellingPrice,
                           UUID supplierId, String supplierName, BigDecimal quantityReceived,
                           BigDecimal quantityAvailable, String expiryStatus, long daysToExpiry, String sourceType,
                           Instant createdAt) {
    }

    public record MovementDto(UUID id, long seq, Instant occurredAt, UUID storeId, String storeName, UUID productId,
                              String productCode, String productName, UUID batchId, String batchNo,
                              String movementType, BigDecimal quantity, BigDecimal unitCost, BigDecimal value,
                              BigDecimal batchBalanceAfter, BigDecimal productBalanceAfter, String referenceType,
                              UUID referenceId, String referenceNo, String reason, String createdByName) {
    }

    public record ExpiryBucket(String bucket, long batches, BigDecimal quantity, BigDecimal value) {
    }

    public record ExpiryReport(int alertDays, LocalDate today, List<ExpiryBucket> buckets,
                               com.finsure.common.api.PageResponse<BatchDto> items) {
    }

    public record ReorderItem(UUID storeId, String storeName, UUID productId, String productCode, String productName,
                              String strength, String packUnitCode, BigDecimal saleableQuantity, BigDecimal minStock,
                              BigDecimal reorderLevel, BigDecimal reorderQuantity, BigDecimal suggestedQuantity,
                              boolean belowMinimum) {
    }

    public record ValuationItem(UUID storeId, String storeName, UUID productId, String productCode, String productName,
                                String strength, BigDecimal quantity, BigDecimal avgCost, BigDecimal fifoValue,
                                BigDecimal weightedAverageValue, BigDecimal expiredQuantity, BigDecimal expiredValue) {
    }

    public record ValuationTotals(BigDecimal quantity, BigDecimal fifoValue, BigDecimal weightedAverageValue,
                                  BigDecimal expiredValue) {
    }

    public record ValuationReport(String method, ValuationTotals totals,
                                  com.finsure.common.api.PageResponse<ValuationItem> items) {
    }
}

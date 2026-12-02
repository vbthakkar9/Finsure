package com.finsure.pharmacy.purchase.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PurchaseDtos {

    private PurchaseDtos() {
    }

    public static final String BATCH_NO = "^[A-Za-z0-9/._-]{1,30}$";
    public static final String PAYMENT_MODES = "^(CASH|BANK_TRANSFER|UPI|CHEQUE|CARD)$";

    /** What the current user may do with a document now. */
    public record Actions(boolean edit, boolean submit, boolean approve, boolean reject, boolean cancel,
                          boolean close, boolean needsApproval) {
    }

    // ---- Purchase orders --------------------------------------------------------

    public record OrderLineRequest(
            @NotNull UUID productId,
            @NotNull @DecimalMin(value = "0.001") @Digits(integer = 15, fraction = 3) BigDecimal quantity,
            @DecimalMin("0") @Digits(integer = 15, fraction = 3) BigDecimal freeQuantity,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal rate,
            @Size(max = 500) String remarks) {
    }

    public record OrderRequest(@NotNull UUID supplierId, LocalDate expectedDate, @Size(max = 1000) String remarks,
                               @NotEmpty @Valid @Size(max = 500) List<OrderLineRequest> lines, Long version) {
    }

    public record OrderListItem(UUID id, String poNo, LocalDate poDate, LocalDate expectedDate, String status,
                                UUID storeId, String storeName, UUID supplierId, String supplierName, int lineCount,
                                BigDecimal estimatedTotal, Instant createdAt) {
    }

    public record OrderLineDto(UUID id, int lineNo, UUID productId, String productCode, String productName,
                               String strength, String packUnitCode, BigDecimal quantity, BigDecimal freeQuantity,
                               BigDecimal rate, BigDecimal receivedQuantity, BigDecimal pendingQuantity,
                               String remarks, BigDecimal mrp, BigDecimal gstRate) {
    }

    public record OrderDto(UUID id, String poNo, LocalDate poDate, LocalDate expectedDate, String status,
                           UUID storeId, String storeName, UUID supplierId, String supplierName, String remarks,
                           BigDecimal estimatedTotal, String createdByName, Instant createdAt, Instant orderedAt,
                           Instant closedAt, List<OrderLineDto> lines, Actions actions, Long version) {
    }

    // ---- Purchase invoices ---------------------------------------------------------

    public record InvoiceLineRequest(
            @NotNull UUID productId,
            UUID poLineId,
            @NotBlank @Pattern(regexp = BATCH_NO) String batchNo,
            LocalDate mfgDate,
            @NotNull LocalDate expiryDate,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal mrp,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal sellingPrice,
            @NotNull @DecimalMin(value = "0.001") @Digits(integer = 15, fraction = 3) BigDecimal quantity,
            @DecimalMin("0") @Digits(integer = 15, fraction = 3) BigDecimal freeQuantity,
            @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal rate,
            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal discountPercent) {
    }

    public record InvoiceRequest(
            @NotNull UUID supplierId,
            UUID purchaseOrderId,
            @NotBlank @Size(max = 50) String supplierInvoiceNo,
            @NotNull LocalDate supplierInvoiceDate,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal supplierTotal,
            @Size(max = 1000) String remarks,
            @NotEmpty @Valid @Size(max = 500) List<InvoiceLineRequest> lines,
            Long version) {
    }

    public record InvoiceListItem(UUID id, String docNo, String supplierInvoiceNo, LocalDate supplierInvoiceDate,
                                  LocalDate receivedDate, LocalDate dueDate, String status, UUID storeId,
                                  String storeName, UUID supplierId, String supplierName, BigDecimal netAmount,
                                  BigDecimal paidAmount, BigDecimal returnedAmount, BigDecimal outstanding,
                                  int lineCount, Instant createdAt) {
    }

    public record InvoiceLineDto(UUID id, int lineNo, UUID productId, String productCode, String productName,
                                 String strength, String packUnitCode, boolean allowLooseSale, UUID poLineId,
                                 String batchNo, LocalDate mfgDate, LocalDate expiryDate, BigDecimal mrp,
                                 BigDecimal sellingPrice, BigDecimal quantity, BigDecimal freeQuantity, BigDecimal rate,
                                 BigDecimal discountPercent, BigDecimal grossAmount, BigDecimal discountAmount,
                                 BigDecimal taxableAmount, String hsnCode, BigDecimal gstRate, BigDecimal cgstAmount,
                                 BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount,
                                 BigDecimal lineTotal, BigDecimal costPrice, UUID batchId, BigDecimal returnedQuantity,
                                 BigDecimal returnableQuantity, BigDecimal batchAvailable) {
    }

    public record InvoiceDto(UUID id, String docNo, String supplierInvoiceNo, LocalDate supplierInvoiceDate,
                             LocalDate receivedDate, LocalDate dueDate, String taxMode, String status, UUID storeId,
                             String storeName, UUID supplierId, String supplierName, String supplierGstin,
                             UUID purchaseOrderId, String poNo, BigDecimal grossAmount, BigDecimal discountAmount,
                             BigDecimal taxableAmount, BigDecimal cgstAmount, BigDecimal sgstAmount,
                             BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal roundOff, BigDecimal netAmount,
                             BigDecimal supplierTotal, BigDecimal paidAmount, BigDecimal returnedAmount,
                             BigDecimal outstanding, String remarks, String createdByName, Instant createdAt,
                             String submittedByName, Instant submittedAt, String approvedByName, Instant approvedAt,
                             String rejectedByName, Instant rejectedAt, String rejectionReason, String postedByName,
                             Instant postedAt, String cancelledByName, Instant cancelledAt, boolean returnAllowed,
                             List<InvoiceLineDto> lines, Actions actions, Long version) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    public record ReasonRequest(@NotNull Long version, @NotBlank @Size(max = 500) String reason) {
    }

    // ---- Purchase returns -------------------------------------------------------------

    public record ReturnLineRequest(
            @NotNull UUID invoiceLineId,
            @NotNull @DecimalMin(value = "0.001") @Digits(integer = 15, fraction = 3) BigDecimal quantity) {
    }

    public record ReturnRequest(@NotNull UUID invoiceId, @Size(max = 500) String reason,
                                @NotEmpty @Valid @Size(max = 500) List<ReturnLineRequest> lines) {
    }

    public record ReturnListItem(UUID id, String docNo, LocalDate returnDate, String status, UUID storeId,
                                 String storeName, UUID supplierId, String supplierName, UUID invoiceId,
                                 String invoiceDocNo, String supplierInvoiceNo, BigDecimal netAmount,
                                 Instant createdAt) {
    }

    public record ReturnLineDto(UUID id, int lineNo, UUID invoiceLineId, UUID productId, String productName,
                                String strength, UUID batchId, String batchNo, LocalDate expiryDate,
                                BigDecimal quantity, BigDecimal rate, BigDecimal taxableAmount, BigDecimal cgstAmount,
                                BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount,
                                BigDecimal lineTotal) {
    }

    public record ReturnDto(UUID id, String docNo, LocalDate returnDate, String status, UUID storeId, String storeName,
                            UUID supplierId, String supplierName, UUID invoiceId, String invoiceDocNo,
                            String supplierInvoiceNo, String reason, BigDecimal taxableAmount, BigDecimal cgstAmount,
                            BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal roundOff,
                            BigDecimal netAmount, String createdByName, Instant createdAt, String postedByName,
                            Instant postedAt, Instant cancelledAt, List<ReturnLineDto> lines, Actions actions,
                            Long version) {
    }

    // ---- Supplier payments ---------------------------------------------------------------

    public record AllocationRequest(@NotNull UUID invoiceId,
                                    @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount) {
    }

    public record PaymentRequest(
            @NotNull UUID supplierId,
            LocalDate paymentDate,
            @NotBlank @Pattern(regexp = PAYMENT_MODES) String mode,
            @Size(max = 100) String reference,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
            @Size(max = 500) String remarks,
            @Valid @Size(max = 500) List<AllocationRequest> allocations) {
    }

    public record AllocationDto(UUID invoiceId, String docNo, String supplierInvoiceNo, BigDecimal amount) {
    }

    public record PaymentDto(UUID id, String paymentNo, LocalDate paymentDate, String mode, String reference,
                             BigDecimal amount, BigDecimal allocatedAmount, BigDecimal unallocatedAmount, String status,
                             UUID storeId, String storeName, UUID supplierId, String supplierName, String remarks,
                             String cancelReason, String createdByName, Instant createdAt, Instant cancelledAt,
                             List<AllocationDto> allocations, boolean canCancel, Long version) {
    }

    // ---- Supplier ledger -------------------------------------------------------------------

    public record LedgerEntry(UUID id, LocalDate entryDate, String entryType, String referenceType, UUID referenceId,
                              String referenceNo, String storeName, String narration, BigDecimal debit,
                              BigDecimal credit, BigDecimal balance) {
    }

    public record OutstandingInvoice(UUID id, String docNo, String supplierInvoiceNo, LocalDate supplierInvoiceDate,
                                     LocalDate dueDate, String storeName, BigDecimal netAmount, BigDecimal paidAmount,
                                     BigDecimal returnedAmount, BigDecimal outstanding, boolean overdue) {
    }

    public record SupplierLedger(UUID supplierId, String supplierName, String supplierCode, boolean organizationWide,
                                 BigDecimal openingBalance, BigDecimal totalCredit, BigDecimal totalDebit,
                                 BigDecimal closingBalance, BigDecimal overdueAmount, List<LedgerEntry> entries,
                                 List<OutstandingInvoice> outstandingInvoices) {
    }
}

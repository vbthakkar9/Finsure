package com.finsure.pharmacy.sales.dto;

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

public final class SalesDtos {

    private SalesDtos() {
    }

    public static final String TENDERS = "^(CASH|UPI|CARD|BANK_TRANSFER|CREDIT)$";
    public static final String REFUND_MODES = "^(CASH|UPI|CARD|BANK_TRANSFER|CREDIT_NOTE)$";
    public static final String RECEIPT_MODES = "^(CASH|BANK_TRANSFER|UPI|CHEQUE|CARD)$";

    // ---- POS support ------------------------------------------------------------------

    public record PosProduct(UUID id, String code, String name, String strength, String genericName,
                             String manufacturerName, String packUnitCode, int unitsPerPack, BigDecimal mrp,
                             BigDecimal price, BigDecimal gstRate, String schedule, boolean prescriptionRequired,
                             BigDecimal stock, LocalDate nearestExpiry, String barcode, boolean sellable) {
    }

    public record SaleBatch(UUID batchId, String batchNo, LocalDate expiryDate, BigDecimal mrp, BigDecimal price,
                            BigDecimal available, BigDecimal quantity, boolean fefoFirst) {
    }

    // ---- Invoices ----------------------------------------------------------------------

    public record SaleLineRequest(
            @NotNull UUID productId,
            @NotNull UUID batchId,
            @NotNull @DecimalMin(value = "1") @Digits(integer = 15, fraction = 3) BigDecimal quantity,
            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal discountPercent) {
    }

    public record TenderRequest(@NotBlank @Pattern(regexp = TENDERS) String mode,
                                @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
                                @Size(max = 100) String reference) {
    }

    public record SaleRequest(
            @NotNull UUID clientRequestId,
            UUID customerId,
            @Size(max = 200) String customerName,
            @Pattern(regexp = "^$|^[6-9][0-9]{9}$") String customerMobile,
            boolean prescriptionConfirmed,
            @Size(max = 500) String remarks,
            @NotEmpty @Valid @Size(max = 200) List<SaleLineRequest> lines,
            @NotEmpty @Valid @Size(max = 10) List<TenderRequest> payments) {
    }

    public record Seller(String storeName, String storeCode, String address, String phone, String drugLicenseNo,
                         String legalName, String gstin, String stateCode) {
    }

    public record InvoiceListItem(UUID id, String invoiceNo, LocalDate invoiceDate, Instant createdAt, UUID storeId,
                                  String storeName, UUID customerId, String customerName, String customerMobile,
                                  BigDecimal netAmount, BigDecimal creditAmount, BigDecimal outstanding,
                                  BigDecimal returnedAmount, String paymentModes, int lineCount,
                                  String createdByName) {
    }

    public record InvoiceLineDto(UUID id, int lineNo, UUID productId, String productCode, String productName,
                                 String strength, String packUnitCode, UUID batchId, String batchNo,
                                 LocalDate expiryDate, BigDecimal quantity, BigDecimal mrp, BigDecimal unitPrice,
                                 BigDecimal discountPercent, BigDecimal grossAmount, BigDecimal discountAmount,
                                 BigDecimal taxableAmount, String hsnCode, BigDecimal gstRate, BigDecimal cgstAmount,
                                 BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount,
                                 BigDecimal lineTotal, String schedule, boolean manualBatch,
                                 BigDecimal returnedQuantity, BigDecimal returnableQuantity) {
    }

    public record TenderDto(String mode, BigDecimal amount, String reference) {
    }

    public record TaxSummary(String hsnCode, BigDecimal gstRate, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst,
                             BigDecimal igst, BigDecimal cess) {
    }

    public record InvoiceDto(UUID id, String invoiceNo, LocalDate invoiceDate, Instant createdAt, UUID storeId,
                             Seller seller, UUID customerId, String customerCode, String customerName,
                             String customerMobile, String customerGstin, String placeOfSupply, String taxMode,
                             String gstScheme, String pricingMode, boolean prescriptionConfirmed, BigDecimal grossAmount,
                             BigDecimal discountAmount, BigDecimal taxableAmount, BigDecimal cgstAmount,
                             BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal roundOff,
                             BigDecimal netAmount, BigDecimal paidAmount, BigDecimal creditAmount,
                             BigDecimal receivedAmount, BigDecimal creditedAmount, BigDecimal returnedAmount,
                             BigDecimal outstanding, String remarks, String createdByName, String printFormat,
                             boolean returnAllowed, List<InvoiceLineDto> lines, List<TenderDto> payments,
                             List<TaxSummary> taxSummary, Long version) {
    }

    // ---- Returns -----------------------------------------------------------------------

    public record ReturnLineRequest(@NotNull UUID invoiceLineId,
                                    @NotNull @DecimalMin(value = "1") @Digits(integer = 15, fraction = 3) BigDecimal quantity) {
    }

    public record ReturnRequest(@NotNull UUID invoiceId, @NotBlank @Pattern(regexp = REFUND_MODES) String refundMode,
                                @Size(max = 100) String refundReference, @Size(max = 500) String reason,
                                @NotEmpty @Valid @Size(max = 200) List<ReturnLineRequest> lines) {
    }

    public record ReturnLineDto(UUID id, int lineNo, UUID invoiceLineId, UUID productId, String productName,
                                String strength, UUID batchId, String batchNo, BigDecimal quantity,
                                BigDecimal taxableAmount, BigDecimal cgstAmount, BigDecimal sgstAmount,
                                BigDecimal igstAmount, BigDecimal cessAmount, BigDecimal lineTotal) {
    }

    public record ReturnDto(UUID id, String creditNoteNo, LocalDate returnDate, Instant createdAt, UUID storeId,
                            String storeName, UUID invoiceId, String invoiceNo, UUID customerId, String customerName,
                            String refundMode, String refundReference, String reason, BigDecimal taxableAmount,
                            BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal cessAmount,
                            BigDecimal roundOff, BigDecimal netAmount, String createdByName,
                            List<ReturnLineDto> lines) {
    }

    // ---- Receipts and ledger ---------------------------------------------------------------

    public record AllocationRequest(@NotNull UUID invoiceId,
                                    @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount) {
    }

    public record ReceiptRequest(@NotNull UUID customerId, LocalDate receiptDate,
                                 @NotBlank @Pattern(regexp = RECEIPT_MODES) String mode,
                                 @Size(max = 100) String reference,
                                 @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
                                 @Size(max = 500) String remarks,
                                 @Valid @Size(max = 500) List<AllocationRequest> allocations) {
    }

    public record CancelRequest(@NotNull Long version, @NotBlank @Size(max = 500) String reason) {
    }

    public record AllocationDto(UUID invoiceId, String invoiceNo, BigDecimal amount) {
    }

    public record ReceiptDto(UUID id, String receiptNo, LocalDate receiptDate, String mode, String reference,
                             BigDecimal amount, BigDecimal allocatedAmount, BigDecimal unallocatedAmount, String status,
                             UUID storeId, String storeName, UUID customerId, String customerName, String remarks,
                             String cancelReason, String createdByName, Instant createdAt, Instant cancelledAt,
                             List<AllocationDto> allocations, boolean canCancel, Long version) {
    }

    public record LedgerEntry(UUID id, LocalDate entryDate, String entryType, String referenceType, UUID referenceId,
                              String referenceNo, String storeName, String narration, BigDecimal debit,
                              BigDecimal credit, BigDecimal balance) {
    }

    public record OutstandingInvoice(UUID id, String invoiceNo, LocalDate invoiceDate, LocalDate dueDate,
                                     String storeName, BigDecimal creditAmount, BigDecimal receivedAmount,
                                     BigDecimal creditedAmount, BigDecimal outstanding, boolean overdue) {
    }

    public record CustomerLedger(UUID customerId, String customerName, String customerCode, String mobile,
                                 boolean organizationWide, BigDecimal creditLimit, BigDecimal openingBalance,
                                 BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closingBalance,
                                 BigDecimal overdueAmount, List<LedgerEntry> entries,
                                 List<OutstandingInvoice> outstandingInvoices) {
    }

    public record CounterSettings(String pricingMode, String roundOffRule, BigDecimal maxDiscountPercent,
                                  List<String> paymentMethods, boolean creditSalesEnabled, String batchSelection,
                                  String printFormat, boolean canOverrideDiscount, boolean canChooseBatch,
                                  boolean canSellOnCredit) {
    }

    /** Balance and limit shown at the counter when a customer is chosen. */
    public record CustomerAccount(UUID customerId, String name, String mobile, BigDecimal creditLimit,
                                  BigDecimal balance, BigDecimal available) {
    }
}

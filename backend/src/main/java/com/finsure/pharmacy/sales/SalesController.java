package com.finsure.pharmacy.sales;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.pharmacy.sales.dto.SalesDtos.CancelRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.CustomerAccount;
import com.finsure.pharmacy.sales.dto.SalesDtos.CustomerLedger;
import com.finsure.pharmacy.sales.dto.SalesDtos.InvoiceDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.InvoiceListItem;
import com.finsure.pharmacy.sales.dto.SalesDtos.PosProduct;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReceiptDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReceiptRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReturnDto;
import com.finsure.pharmacy.sales.dto.SalesDtos.ReturnRequest;
import com.finsure.pharmacy.sales.dto.SalesDtos.SaleBatch;
import com.finsure.pharmacy.sales.dto.SalesDtos.SaleRequest;
import com.finsure.pharmacy.sales.invoice.SalesInvoiceService;
import com.finsure.pharmacy.sales.receipt.CustomerLedgerService;
import com.finsure.pharmacy.sales.receipt.CustomerReceiptService;
import com.finsure.pharmacy.sales.returns.SalesReturnService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Counter billing, sales invoices and returns, customer receipts and the customer ledger. */
@Tag(name = "Sales")
@RestController
@RequiredArgsConstructor
public class SalesController {

    private final SalesQueryService pos;
    private final SalesInvoiceService invoices;
    private final SalesReturnService returns;
    private final CustomerReceiptService receipts;
    private final CustomerLedgerService ledger;

    // ---- counter

    @Operation(summary = "Products for the counter with saleable stock (q matches name, code or an exact barcode)")
    @GetMapping("/api/v1/sales/products")
    public ApiResponse<List<PosProduct>> products(@RequestParam(required = false) String q,
                                                  @RequestParam(defaultValue = "15") int size) {
        return ApiResponse.ok(pos.products(q, size));
    }

    @Operation(summary = "FEFO batch split of a quantity")
    @GetMapping("/api/v1/sales/allocate")
    public ApiResponse<List<SaleBatch>> allocate(@RequestParam UUID productId, @RequestParam BigDecimal quantity) {
        return ApiResponse.ok(pos.allocate(productId, quantity));
    }

    @GetMapping("/api/v1/sales/products/{productId}/batches")
    public ApiResponse<List<SaleBatch>> batches(@PathVariable UUID productId) {
        return ApiResponse.ok(pos.batches(productId));
    }

    @Operation(summary = "Billing settings of the header store, for the counter")
    @GetMapping("/api/v1/sales/settings")
    public ApiResponse<com.finsure.pharmacy.sales.dto.SalesDtos.CounterSettings> settings() {
        return ApiResponse.ok(pos.settings());
    }

    @GetMapping("/api/v1/sales/customers/{customerId}/account")
    public ApiResponse<CustomerAccount> account(@PathVariable UUID customerId) {
        return ApiResponse.ok(pos.account(customerId));
    }

    // ---- invoices

    @Operation(summary = "Bill: posts the invoice, stock and credit at once (idempotent on clientRequestId)")
    @PostMapping("/api/v1/sales-invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InvoiceDto> sell(@Valid @RequestBody SaleRequest request) {
        return ApiResponse.ok(invoices.create(request));
    }

    @GetMapping("/api/v1/sales-invoices")
    public ApiResponse<PageResponse<InvoiceListItem>> invoices(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID customerId, @RequestParam(required = false) String mode,
            @RequestParam(defaultValue = "false") boolean credit, @RequestParam(required = false) UUID storeId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(invoices.list(q, from, to, customerId, mode, credit, storeId, page, size));
    }

    @GetMapping("/api/v1/sales-invoices/{id}")
    public ApiResponse<InvoiceDto> invoice(@PathVariable UUID id) {
        return ApiResponse.ok(invoices.get(id));
    }

    // ---- returns

    @Operation(summary = "Take goods back against an invoice (posts the credit note at once)")
    @PostMapping("/api/v1/sales-returns")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReturnDto> createReturn(@Valid @RequestBody ReturnRequest request) {
        return ApiResponse.ok(returns.create(request));
    }

    @GetMapping("/api/v1/sales-returns")
    public ApiResponse<PageResponse<ReturnDto>> returns(@RequestParam(required = false) String q,
                                                        @RequestParam(required = false) UUID invoiceId,
                                                        @RequestParam(required = false) UUID storeId,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(returns.list(q, invoiceId, storeId, page, size));
    }

    @GetMapping("/api/v1/sales-returns/{id}")
    public ApiResponse<ReturnDto> salesReturn(@PathVariable UUID id) {
        return ApiResponse.ok(returns.get(id));
    }

    // ---- receipts and ledger

    @PostMapping("/api/v1/customer-receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReceiptDto> receive(@Valid @RequestBody ReceiptRequest request) {
        return ApiResponse.ok(receipts.create(request));
    }

    @GetMapping("/api/v1/customer-receipts")
    public ApiResponse<PageResponse<ReceiptDto>> receipts(@RequestParam(required = false) UUID customerId,
                                                          @RequestParam(required = false) String status,
                                                          @RequestParam(required = false) String q,
                                                          @RequestParam(required = false) UUID storeId,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(receipts.list(customerId, status, q, storeId, page, size));
    }

    @PostMapping("/api/v1/customer-receipts/{id}/cancel")
    public ApiResponse<ReceiptDto> cancelReceipt(@PathVariable UUID id, @Valid @RequestBody CancelRequest request) {
        return ApiResponse.ok(receipts.cancel(id, request.version(), request.reason()));
    }

    @GetMapping("/api/v1/customers/{id}/ledger")
    public ApiResponse<CustomerLedger> customerLedger(
            @PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(ledger.ledger(id, from, to));
    }
}

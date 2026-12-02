package com.finsure.pharmacy.purchase;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceListItem;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.InvoiceRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderListItem;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.OrderRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.PaymentDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.PaymentRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReasonRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnDto;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnListItem;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.ReturnRequest;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.SupplierLedger;
import com.finsure.pharmacy.purchase.dto.PurchaseDtos.VersionRequest;
import com.finsure.pharmacy.purchase.invoice.PurchaseInvoiceService;
import com.finsure.pharmacy.purchase.ledger.SupplierLedgerService;
import com.finsure.pharmacy.purchase.order.PurchaseOrderService;
import com.finsure.pharmacy.purchase.payment.SupplierPaymentService;
import com.finsure.pharmacy.purchase.returns.PurchaseReturnService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Purchase orders, purchase invoices, purchase returns, supplier payments and the supplier
 * ledger. Documents are created in the header store; permissions are checked per store in the
 * services.
 */
@Tag(name = "Purchase")
@RestController
@RequiredArgsConstructor
public class PurchaseController {

    private final PurchaseOrderService orders;
    private final PurchaseInvoiceService invoices;
    private final PurchaseReturnService returns;
    private final SupplierPaymentService payments;
    private final SupplierLedgerService ledger;

    // ---- purchase orders

    @GetMapping("/api/v1/purchase-orders")
    public ApiResponse<PageResponse<OrderListItem>> orders(@RequestParam(required = false) String status,
                                                           @RequestParam(required = false) UUID supplierId,
                                                           @RequestParam(required = false) String q,
                                                           @RequestParam(defaultValue = "false") boolean open,
                                                           @RequestParam(required = false) UUID storeId,
                                                           @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(orders.list(status, supplierId, q, open, storeId, page, size));
    }

    @GetMapping("/api/v1/purchase-orders/{id}")
    public ApiResponse<OrderDto> order(@PathVariable UUID id) {
        return ApiResponse.ok(orders.get(id));
    }

    @PostMapping("/api/v1/purchase-orders")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OrderDto> createOrder(@Valid @RequestBody OrderRequest request) {
        return ApiResponse.ok(orders.create(request));
    }

    @PutMapping("/api/v1/purchase-orders/{id}")
    public ApiResponse<OrderDto> updateOrder(@PathVariable UUID id, @Valid @RequestBody OrderRequest request) {
        return ApiResponse.ok(orders.update(id, request));
    }

    @Operation(summary = "Place a draft order with the supplier")
    @PostMapping("/api/v1/purchase-orders/{id}/place")
    public ApiResponse<OrderDto> placeOrder(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(orders.place(id, request.version()));
    }

    @PostMapping("/api/v1/purchase-orders/{id}/close")
    public ApiResponse<OrderDto> closeOrder(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(orders.close(id, request.version()));
    }

    @PostMapping("/api/v1/purchase-orders/{id}/cancel")
    public ApiResponse<OrderDto> cancelOrder(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(orders.cancel(id, request.version()));
    }

    // ---- purchase invoices

    @GetMapping("/api/v1/purchase-invoices")
    public ApiResponse<PageResponse<InvoiceListItem>> invoices(@RequestParam(required = false) String status,
                                                               @RequestParam(required = false) UUID supplierId,
                                                               @RequestParam(required = false) String q,
                                                               @RequestParam(defaultValue = "false") boolean outstanding,
                                                               @RequestParam(required = false) UUID storeId,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(invoices.list(status, supplierId, q, outstanding, storeId, page, size));
    }

    @GetMapping("/api/v1/purchase-invoices/{id}")
    public ApiResponse<InvoiceDto> invoice(@PathVariable UUID id) {
        return ApiResponse.ok(invoices.get(id));
    }

    @Operation(summary = "Enter a supplier invoice as a draft in the header store")
    @PostMapping("/api/v1/purchase-invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InvoiceDto> createInvoice(@Valid @RequestBody InvoiceRequest request) {
        return ApiResponse.ok(invoices.create(request));
    }

    @PutMapping("/api/v1/purchase-invoices/{id}")
    public ApiResponse<InvoiceDto> updateInvoice(@PathVariable UUID id, @Valid @RequestBody InvoiceRequest request) {
        return ApiResponse.ok(invoices.update(id, request));
    }

    @Operation(summary = "Submit: posts stock and the payable, or waits for approval when required")
    @PostMapping("/api/v1/purchase-invoices/{id}/submit")
    public ApiResponse<InvoiceDto> submitInvoice(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(invoices.submit(id, request.version()));
    }

    @PostMapping("/api/v1/purchase-invoices/{id}/approve")
    public ApiResponse<InvoiceDto> approveInvoice(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(invoices.approve(id, request.version()));
    }

    @PostMapping("/api/v1/purchase-invoices/{id}/reject")
    public ApiResponse<InvoiceDto> rejectInvoice(@PathVariable UUID id, @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(invoices.reject(id, request.version(), request.reason()));
    }

    @PostMapping("/api/v1/purchase-invoices/{id}/cancel")
    public ApiResponse<InvoiceDto> cancelInvoice(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(invoices.cancel(id, request.version()));
    }

    // ---- purchase returns

    @GetMapping("/api/v1/purchase-returns")
    public ApiResponse<PageResponse<ReturnListItem>> returns(@RequestParam(required = false) String status,
                                                             @RequestParam(required = false) UUID supplierId,
                                                             @RequestParam(required = false) UUID invoiceId,
                                                             @RequestParam(required = false) String q,
                                                             @RequestParam(required = false) UUID storeId,
                                                             @RequestParam(defaultValue = "0") int page,
                                                             @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(returns.list(status, supplierId, invoiceId, q, storeId, page, size));
    }

    @GetMapping("/api/v1/purchase-returns/{id}")
    public ApiResponse<ReturnDto> purchaseReturn(@PathVariable UUID id) {
        return ApiResponse.ok(returns.get(id));
    }

    @Operation(summary = "Create a draft return against a posted invoice of the header store")
    @PostMapping("/api/v1/purchase-returns")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReturnDto> createReturn(@Valid @RequestBody ReturnRequest request) {
        return ApiResponse.ok(returns.create(request));
    }

    @PostMapping("/api/v1/purchase-returns/{id}/post")
    public ApiResponse<ReturnDto> postReturn(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(returns.post(id, request.version()));
    }

    @PostMapping("/api/v1/purchase-returns/{id}/cancel")
    public ApiResponse<ReturnDto> cancelReturn(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(returns.cancel(id, request.version()));
    }

    // ---- supplier payments

    @GetMapping("/api/v1/supplier-payments")
    public ApiResponse<PageResponse<PaymentDto>> payments(@RequestParam(required = false) UUID supplierId,
                                                          @RequestParam(required = false) String status,
                                                          @RequestParam(required = false) String q,
                                                          @RequestParam(required = false) UUID storeId,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(payments.list(supplierId, status, q, storeId, page, size));
    }

    @GetMapping("/api/v1/supplier-payments/{id}")
    public ApiResponse<PaymentDto> payment(@PathVariable UUID id) {
        return ApiResponse.ok(payments.get(id));
    }

    @Operation(summary = "Record a payment to a supplier (posted at once) with optional invoice allocations")
    @PostMapping("/api/v1/supplier-payments")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PaymentDto> createPayment(@Valid @RequestBody PaymentRequest request) {
        return ApiResponse.ok(payments.create(request));
    }

    @PostMapping("/api/v1/supplier-payments/{id}/cancel")
    public ApiResponse<PaymentDto> cancelPayment(@PathVariable UUID id, @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(payments.cancel(id, request.version(), request.reason()));
    }

    // ---- supplier ledger

    @Operation(summary = "Supplier ledger with running balance and outstanding invoices")
    @GetMapping("/api/v1/suppliers/{id}/ledger")
    public ApiResponse<SupplierLedger> supplierLedger(
            @PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(ledger.ledger(id, from, to));
    }
}

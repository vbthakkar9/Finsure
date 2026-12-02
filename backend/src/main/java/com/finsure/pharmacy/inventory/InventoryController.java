package com.finsure.pharmacy.inventory;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.pharmacy.inventory.document.InventoryDocumentService;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.BatchDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.CountEntryRequest;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.DocumentDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.DocumentListItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.DocumentRequest;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ExpiryReport;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.MovementDto;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.RejectRequest;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ReorderItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.StockItem;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.ValuationReport;
import com.finsure.pharmacy.inventory.dto.InventoryDtos.VersionRequest;
import com.finsure.pharmacy.inventory.report.InventoryQueryService;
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
import java.util.List;
import java.util.UUID;

/**
 * Stock views and inventory documents. Reads cover the header store, or every accessible store at
 * organization level; documents are created in the header store. Permissions are checked in the
 * services, per store.
 */
@Tag(name = "Inventory")
@RestController
@RequiredArgsConstructor
public class InventoryController {

    private final InventoryQueryService queryService;
    private final InventoryDocumentService documentService;

    @Operation(summary = "Stock per store and product (filter: ALL, IN_STOCK, ZERO, LOW, EXPIRED)")
    @GetMapping("/api/v1/stock")
    public ApiResponse<PageResponse<StockItem>> stock(@RequestParam(required = false) String q,
                                                      @RequestParam(required = false) UUID categoryId,
                                                      @RequestParam(required = false) String filter,
                                                      @RequestParam(required = false) UUID storeId,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(queryService.stock(q, categoryId, filter, storeId, page, size));
    }

    @Operation(summary = "Batches of a product")
    @GetMapping("/api/v1/stock/products/{productId}/batches")
    public ApiResponse<List<BatchDto>> batches(@PathVariable UUID productId,
                                               @RequestParam(required = false) UUID storeId,
                                               @RequestParam(defaultValue = "false") boolean includeEmpty) {
        return ApiResponse.ok(queryService.batches(productId, storeId, includeEmpty));
    }

    @Operation(summary = "Stock ledger (newest first)")
    @GetMapping("/api/v1/stock/ledger")
    public ApiResponse<PageResponse<MovementDto>> ledger(
            @RequestParam(required = false) UUID productId, @RequestParam(required = false) UUID batchId,
            @RequestParam(required = false) UUID storeId, @RequestParam(required = false) String type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID referenceId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(queryService.ledger(productId, batchId, storeId, type, from, to, referenceId, page, size));
    }

    @Operation(summary = "Expiry report (bucket: EXPIRED, D30, D60, D90, ALERT)")
    @GetMapping("/api/v1/stock/expiry")
    public ApiResponse<ExpiryReport> expiry(@RequestParam(required = false) String bucket,
                                            @RequestParam(required = false) UUID supplierId,
                                            @RequestParam(required = false) UUID storeId,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(queryService.expiry(bucket, supplierId, storeId, page, size));
    }

    @Operation(summary = "Low stock and reorder suggestions")
    @GetMapping("/api/v1/stock/reorder")
    public ApiResponse<PageResponse<ReorderItem>> reorder(@RequestParam(required = false) String q,
                                                          @RequestParam(required = false) UUID storeId,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(queryService.reorder(q, storeId, page, size));
    }

    @Operation(summary = "Stock valuation (FIFO batch cost and weighted average)")
    @GetMapping("/api/v1/stock/valuation")
    public ApiResponse<ValuationReport> valuation(@RequestParam(required = false) String q,
                                                  @RequestParam(required = false) UUID storeId,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(queryService.valuation(q, storeId, page, size));
    }

    // ------------------------------------------------------------------ documents

    @GetMapping("/api/v1/inventory-documents")
    public ApiResponse<PageResponse<DocumentListItem>> documents(@RequestParam(required = false) String type,
                                                                 @RequestParam(required = false) String status,
                                                                 @RequestParam(required = false) String q,
                                                                 @RequestParam(required = false) UUID storeId,
                                                                 @RequestParam(defaultValue = "0") int page,
                                                                 @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(documentService.list(type, status, q, storeId, page, size));
    }

    @GetMapping("/api/v1/inventory-documents/{id}")
    public ApiResponse<DocumentDto> document(@PathVariable UUID id) {
        return ApiResponse.ok(documentService.get(id));
    }

    @Operation(summary = "Create a draft in the header store (a COUNT snapshots the store's batches)")
    @PostMapping("/api/v1/inventory-documents")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DocumentDto> create(@Valid @RequestBody DocumentRequest request) {
        return ApiResponse.ok(documentService.create(request));
    }

    @PutMapping("/api/v1/inventory-documents/{id}")
    public ApiResponse<DocumentDto> update(@PathVariable UUID id, @Valid @RequestBody DocumentRequest request) {
        return ApiResponse.ok(documentService.update(id, request));
    }

    @Operation(summary = "Enter counted quantities of a draft stock count")
    @PutMapping("/api/v1/inventory-documents/{id}/counts")
    public ApiResponse<DocumentDto> counts(@PathVariable UUID id, @Valid @RequestBody CountEntryRequest request) {
        return ApiResponse.ok(documentService.saveCounts(id, request));
    }

    @Operation(summary = "Submit: posts, or waits for approval when the store requires it")
    @PostMapping("/api/v1/inventory-documents/{id}/submit")
    public ApiResponse<DocumentDto> submit(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(documentService.submit(id, request.version()));
    }

    @PostMapping("/api/v1/inventory-documents/{id}/approve")
    public ApiResponse<DocumentDto> approve(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(documentService.approve(id, request.version()));
    }

    @PostMapping("/api/v1/inventory-documents/{id}/reject")
    public ApiResponse<DocumentDto> reject(@PathVariable UUID id, @Valid @RequestBody RejectRequest request) {
        return ApiResponse.ok(documentService.reject(id, request));
    }

    @PostMapping("/api/v1/inventory-documents/{id}/cancel")
    public ApiResponse<DocumentDto> cancel(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(documentService.cancel(id, request.version()));
    }
}

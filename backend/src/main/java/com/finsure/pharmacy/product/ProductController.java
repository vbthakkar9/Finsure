package com.finsure.pharmacy.product;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.pharmacy.product.dto.ProductDtos.BarcodeDto;
import com.finsure.pharmacy.product.dto.ProductDtos.BarcodeRequest;
import com.finsure.pharmacy.product.dto.ProductDtos.HistoryEntry;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductDto;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductListItem;
import com.finsure.pharmacy.product.dto.ProductDtos.ProductRequest;
import com.finsure.pharmacy.product.dto.ProductDtos.SimilarProduct;
import com.finsure.pharmacy.product.dto.ProductDtos.StoreSettingDto;
import com.finsure.pharmacy.product.dto.ProductDtos.StoreSettingRequest;
import com.finsure.pharmacy.product.importing.ProductImportDtos.ImportResult;
import com.finsure.pharmacy.product.importing.ProductImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/**
 * The organization's product catalogue. In a store context (X-Store-Id) products carry that
 * store's effective price and availability.
 */
@Tag(name = "Products")
@RestController
@RequestMapping("/api/v1/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;
    private final ProductBarcodeService barcodeService;
    private final StoreProductService storeProductService;
    private final ProductImportService importService;

    @Operation(summary = "Search products (q matches name, generic name, code or an exact barcode)")
    @GetMapping
    public ApiResponse<PageResponse<ProductListItem>> list(@RequestParam(required = false) String q,
                                                           @RequestParam(required = false) UUID categoryId,
                                                           @RequestParam(required = false) UUID manufacturerId,
                                                           @RequestParam(required = false) String schedule,
                                                           @RequestParam(required = false) String status,
                                                           @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(productService.list(q, categoryId, manufacturerId, schedule, status, page, size));
    }

    @Operation(summary = "Products with a similar name (duplicate warning)")
    @GetMapping("/similar")
    public ApiResponse<List<SimilarProduct>> similar(@RequestParam String name,
                                                     @RequestParam(required = false) UUID excludeId) {
        return ApiResponse.ok(productService.similar(name, excludeId));
    }

    @Operation(summary = "Find a product by barcode")
    @GetMapping("/lookup")
    public ApiResponse<ProductDto> lookup(@RequestParam String barcode) {
        return ApiResponse.ok(productService.lookup(barcode));
    }

    @Operation(summary = "Import products from an Excel sheet: preview (dryRun) or create all rows, all or nothing")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportResult> importProducts(@RequestPart("file") MultipartFile file,
                                                    @RequestParam(defaultValue = "true") boolean dryRun) {
        return ApiResponse.ok(importService.importFile(file, dryRun));
    }

    @Operation(summary = "Excel template for the product import, with the organization's valid values")
    @GetMapping("/import/template")
    public ResponseEntity<byte[]> importTemplate() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("product-import-template.xlsx").build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(importService.template());
    }

    @GetMapping("/{id}")
    public ApiResponse<ProductDto> get(@PathVariable UUID id) {
        return ApiResponse.ok(productService.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProductDto> create(@Valid @RequestBody ProductRequest request) {
        return ApiResponse.ok(productService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<ProductDto> update(@PathVariable UUID id, @Valid @RequestBody ProductRequest request) {
        return ApiResponse.ok(productService.update(id, request));
    }

    @GetMapping("/{id}/history")
    public ApiResponse<PageResponse<HistoryEntry>> history(@PathVariable UUID id,
                                                           @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(productService.history(id, page, size));
    }

    // ------------------------------------------------------------ barcodes

    @PostMapping("/{id}/barcodes")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<BarcodeDto>> addBarcode(@PathVariable UUID id, @Valid @RequestBody BarcodeRequest request) {
        return ApiResponse.ok(barcodeService.add(id, request.barcode()));
    }

    @Operation(summary = "Generate an in-store EAN-13 barcode")
    @PostMapping("/{id}/barcodes/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<BarcodeDto>> generateBarcode(@PathVariable UUID id) {
        return ApiResponse.ok(barcodeService.generate(id));
    }

    @PostMapping("/{id}/barcodes/{barcodeId}/make-primary")
    public ApiResponse<List<BarcodeDto>> makePrimary(@PathVariable UUID id, @PathVariable UUID barcodeId) {
        return ApiResponse.ok(barcodeService.makePrimary(id, barcodeId));
    }

    @DeleteMapping("/{id}/barcodes/{barcodeId}")
    public ApiResponse<List<BarcodeDto>> removeBarcode(@PathVariable UUID id, @PathVariable UUID barcodeId) {
        return ApiResponse.ok(barcodeService.remove(id, barcodeId));
    }

    // ------------------------------------------------------------ store settings

    @Operation(summary = "The product's settings in each store the user can access")
    @GetMapping("/{id}/store-settings")
    public ApiResponse<List<StoreSettingDto>> storeSettings(@PathVariable UUID id) {
        return ApiResponse.ok(storeProductService.list(id));
    }

    @PutMapping("/{id}/store-settings/{storeId}")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'PRODUCT_PRICE_MANAGE')")
    public ApiResponse<StoreSettingDto> saveStoreSetting(@PathVariable UUID id, @PathVariable UUID storeId,
                                                         @Valid @RequestBody StoreSettingRequest request) {
        return ApiResponse.ok(storeProductService.save(id, storeId, request));
    }

    @Operation(summary = "Remove the store's overrides (use the catalogue values)")
    @DeleteMapping("/{id}/store-settings/{storeId}")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'PRODUCT_PRICE_MANAGE')")
    public ApiResponse<StoreSettingDto> resetStoreSetting(@PathVariable UUID id, @PathVariable UUID storeId) {
        return ApiResponse.ok(storeProductService.reset(id, storeId));
    }
}

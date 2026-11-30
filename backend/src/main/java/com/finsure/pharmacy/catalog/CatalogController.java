package com.finsure.pharmacy.catalog;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.CategoryDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.CategoryRequest;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.ManufacturerDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.ManufacturerRequest;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.TaxCategoryDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.TaxCategoryRequest;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.UnitDto;
import com.finsure.pharmacy.catalog.dto.CatalogDtos.UnitRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Product setup of the selected organization (PRODUCT_VIEW to read, PRODUCT_MANAGE to change). */
@Tag(name = "Product setup")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CatalogController {

    private final CatalogService catalogService;

    @GetMapping("/units")
    public ApiResponse<List<UnitDto>> units() {
        return ApiResponse.ok(catalogService.units());
    }

    @PostMapping("/units")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UnitDto> createUnit(@Valid @RequestBody UnitRequest request) {
        return ApiResponse.ok(catalogService.createUnit(request));
    }

    @PutMapping("/units/{id}")
    public ApiResponse<UnitDto> updateUnit(@PathVariable UUID id, @Valid @RequestBody UnitRequest request) {
        return ApiResponse.ok(catalogService.updateUnit(id, request));
    }

    @Operation(summary = "GST tax categories (CGST/SGST/IGST split derived from the rate)")
    @GetMapping("/tax-categories")
    public ApiResponse<List<TaxCategoryDto>> taxCategories() {
        return ApiResponse.ok(catalogService.taxCategories());
    }

    @PostMapping("/tax-categories")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TaxCategoryDto> createTaxCategory(@Valid @RequestBody TaxCategoryRequest request) {
        return ApiResponse.ok(catalogService.createTaxCategory(request));
    }

    @PutMapping("/tax-categories/{id}")
    public ApiResponse<TaxCategoryDto> updateTaxCategory(@PathVariable UUID id, @Valid @RequestBody TaxCategoryRequest request) {
        return ApiResponse.ok(catalogService.updateTaxCategory(id, request));
    }

    @GetMapping("/product-categories")
    public ApiResponse<List<CategoryDto>> categories() {
        return ApiResponse.ok(catalogService.categories());
    }

    @PostMapping("/product-categories")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CategoryDto> createCategory(@Valid @RequestBody CategoryRequest request) {
        return ApiResponse.ok(catalogService.createCategory(request));
    }

    @PutMapping("/product-categories/{id}")
    public ApiResponse<CategoryDto> updateCategory(@PathVariable UUID id, @Valid @RequestBody CategoryRequest request) {
        return ApiResponse.ok(catalogService.updateCategory(id, request));
    }

    @GetMapping("/manufacturers")
    public ApiResponse<PageResponse<ManufacturerDto>> manufacturers(@RequestParam(required = false) String q,
                                                                     @RequestParam(required = false) String status,
                                                                     @RequestParam(defaultValue = "0") int page,
                                                                     @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(catalogService.manufacturers(q, status, page, size));
    }

    @PostMapping("/manufacturers")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ManufacturerDto> createManufacturer(@Valid @RequestBody ManufacturerRequest request) {
        return ApiResponse.ok(catalogService.createManufacturer(request));
    }

    @PutMapping("/manufacturers/{id}")
    public ApiResponse<ManufacturerDto> updateManufacturer(@PathVariable UUID id, @Valid @RequestBody ManufacturerRequest request) {
        return ApiResponse.ok(catalogService.updateManufacturer(id, request));
    }
}

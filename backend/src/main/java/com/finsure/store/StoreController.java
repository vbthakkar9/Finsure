package com.finsure.store;

import com.finsure.common.api.ApiResponse;
import com.finsure.store.dto.StoreDtos.BranchDto;
import com.finsure.store.dto.StoreDtos.BranchRequest;
import com.finsure.store.dto.StoreDtos.CreateStoreRequest;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsRequest;
import com.finsure.store.dto.StoreDtos.UpdateStoreRequest;
import com.finsure.store.dto.StoreDtos.WarehouseDto;
import com.finsure.store.dto.StoreDtos.WarehouseRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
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

@Tag(name = "Stores")
@RestController
@RequestMapping("/api/v1/stores")
@RequiredArgsConstructor
public class StoreController {

    private final StoreService storeService;

    @Operation(summary = "Stores of the selected organization accessible to the user")
    @GetMapping
    public ApiResponse<List<StoreDto>> list(@RequestParam(required = false) UUID companyId) {
        return ApiResponse.ok(storeService.listAccessible(companyId));
    }

    @Operation(summary = "Create a store under a company (STORE_MANAGE on the company)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<StoreDto> create(@Valid @RequestBody CreateStoreRequest request) {
        return ApiResponse.ok(storeService.create(request));
    }

    @GetMapping("/{storeId}")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_VIEW')")
    public ApiResponse<StoreDto> get(@PathVariable UUID storeId) {
        return ApiResponse.ok(storeService.get(storeId));
    }

    @PutMapping("/{storeId}")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_MANAGE')")
    public ApiResponse<StoreDto> update(@PathVariable UUID storeId, @Valid @RequestBody UpdateStoreRequest request) {
        return ApiResponse.ok(storeService.update(storeId, request));
    }

    @Operation(summary = "Receipt and pharmacist details of the store")
    @GetMapping("/{storeId}/settings")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_VIEW')")
    public ApiResponse<StoreSettingsDto> settings(@PathVariable UUID storeId) {
        return ApiResponse.ok(storeService.settings(storeId));
    }

    @PutMapping("/{storeId}/settings")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_MANAGE')")
    public ApiResponse<StoreSettingsDto> updateSettings(@PathVariable UUID storeId,
                                                        @Valid @RequestBody StoreSettingsRequest request) {
        return ApiResponse.ok(storeService.updateSettings(storeId, request));
    }

    @GetMapping("/{storeId}/warehouses")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_VIEW')")
    public ApiResponse<List<WarehouseDto>> warehouses(@PathVariable UUID storeId) {
        return ApiResponse.ok(storeService.warehouses(storeId));
    }

    @PostMapping("/{storeId}/warehouses")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'WAREHOUSE_MANAGE')")
    public ApiResponse<WarehouseDto> addWarehouse(@PathVariable UUID storeId, @Valid @RequestBody WarehouseRequest request) {
        return ApiResponse.ok(storeService.addWarehouse(storeId, request));
    }

    @GetMapping("/{storeId}/branches")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'STORE_VIEW')")
    public ApiResponse<List<BranchDto>> branches(@PathVariable UUID storeId) {
        return ApiResponse.ok(storeService.branches(storeId));
    }

    @PostMapping("/{storeId}/branches")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'BRANCH_MANAGE')")
    public ApiResponse<BranchDto> addBranch(@PathVariable UUID storeId, @Valid @RequestBody BranchRequest request) {
        return ApiResponse.ok(storeService.addBranch(storeId, request));
    }

    @PutMapping("/{storeId}/branches/{branchId}")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'BRANCH_MANAGE')")
    public ApiResponse<BranchDto> updateBranch(@PathVariable UUID storeId, @PathVariable UUID branchId,
                                               @Valid @RequestBody BranchRequest request) {
        return ApiResponse.ok(storeService.updateBranch(storeId, branchId, request));
    }

    @PostMapping("/{storeId}/branches/{branchId}/deactivate")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'BRANCH_MANAGE')")
    public ApiResponse<BranchDto> deactivateBranch(@PathVariable UUID storeId, @PathVariable UUID branchId) {
        return ApiResponse.ok(storeService.setBranchStatus(storeId, branchId, false));
    }

    @PostMapping("/{storeId}/branches/{branchId}/activate")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'BRANCH_MANAGE')")
    public ApiResponse<BranchDto> activateBranch(@PathVariable UUID storeId, @PathVariable UUID branchId) {
        return ApiResponse.ok(storeService.setBranchStatus(storeId, branchId, true));
    }

    @PutMapping("/{storeId}/warehouses/{warehouseId}")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'WAREHOUSE_MANAGE')")
    public ApiResponse<WarehouseDto> updateWarehouse(@PathVariable UUID storeId, @PathVariable UUID warehouseId,
                                                     @Valid @RequestBody WarehouseRequest request) {
        return ApiResponse.ok(storeService.updateWarehouse(storeId, warehouseId, request));
    }

    @PostMapping("/{storeId}/warehouses/{warehouseId}/deactivate")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'WAREHOUSE_MANAGE')")
    public ApiResponse<WarehouseDto> deactivateWarehouse(@PathVariable UUID storeId, @PathVariable UUID warehouseId) {
        return ApiResponse.ok(storeService.setWarehouseStatus(storeId, warehouseId, false));
    }

    @PostMapping("/{storeId}/warehouses/{warehouseId}/activate")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'WAREHOUSE_MANAGE')")
    public ApiResponse<WarehouseDto> activateWarehouse(@PathVariable UUID storeId, @PathVariable UUID warehouseId) {
        return ApiResponse.ok(storeService.setWarehouseStatus(storeId, warehouseId, true));
    }

    @Operation(summary = "Make a warehouse the store's default stock location")
    @PostMapping("/{storeId}/warehouses/{warehouseId}/make-default")
    @PreAuthorize("@commonAuthorizationService.hasStorePermission(authentication, #storeId, 'WAREHOUSE_MANAGE')")
    public ApiResponse<WarehouseDto> makeDefaultWarehouse(@PathVariable UUID storeId, @PathVariable UUID warehouseId) {
        return ApiResponse.ok(storeService.makeDefaultWarehouse(storeId, warehouseId));
    }
}

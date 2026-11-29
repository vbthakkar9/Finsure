package com.finsure.store;

import com.finsure.common.api.ApiResponse;
import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsRequest;
import com.finsure.store.dto.StoreDtos.UpdateStoreRequest;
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
    public ApiResponse<List<StoreDto>> list() {
        return ApiResponse.ok(storeService.listAccessible());
    }

    @Operation(summary = "Create a store (organization-level STORE_MANAGE, plan store limit)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<StoreDto> create(@Valid @RequestBody StoreDetails request) {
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
}

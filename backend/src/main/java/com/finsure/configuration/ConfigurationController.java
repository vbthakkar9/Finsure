package com.finsure.configuration;

import com.finsure.authorization.BusinessContextResolver;
import com.finsure.common.api.ApiResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.dto.ConfigAdminDtos.ChainView;
import com.finsure.configuration.dto.ConfigAdminDtos.HistoryEntry;
import com.finsure.configuration.dto.ConfigAdminDtos.ScopeView;
import com.finsure.configuration.dto.ConfigValueDto;
import com.finsure.configuration.dto.EffectiveConfigDto;
import com.finsure.configuration.dto.SetConfigValueRequest;
import com.finsure.security.principal.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Tag(name = "Configuration")
@RestController
@RequestMapping("/api/v1/configurations")
@RequiredArgsConstructor
public class ConfigurationController {

    private final ConfigurationService configurationService;
    private final BusinessContextResolver contextResolver;

    @Operation(summary = "Effective configuration for the selected organization/company/store and the current user")
    @GetMapping("/effective")
    @PreAuthorize("@commonAuthorizationService.hasPermission(authentication, 'CONFIG_VIEW')")
    public ApiResponse<List<EffectiveConfigDto>> effective() {
        var ctx = contextResolver.resolve(SecurityUtils.currentUserId());
        return ApiResponse.ok(configurationService.effective(ConfigChain.of(ctx)));
    }

    @Operation(summary = "Effective configuration as seen at an explicit level (CONFIG_VIEW there; platform administrator for PLATFORM)")
    @GetMapping("/view")
    public ApiResponse<ScopeView> view(@RequestParam String scope, @RequestParam(required = false) String scopeId) {
        ConfigScope s = parseScope(scope);
        return ApiResponse.ok(configurationService.view(s, parseScopeId(s, scopeId)));
    }

    @Operation(summary = "Value stored at each inheritance level for one key, and which level wins")
    @GetMapping("/keys/{key}/chain")
    public ApiResponse<ChainView> chain(@PathVariable String key, @RequestParam String scope,
                                        @RequestParam(required = false) String scopeId) {
        ConfigScope s = parseScope(scope);
        return ApiResponse.ok(configurationService.chain(key, s, parseScopeId(s, scopeId)));
    }

    @Operation(summary = "Configuration change history at a level (with key: that key across the chain)")
    @GetMapping("/history")
    public ApiResponse<List<HistoryEntry>> history(@RequestParam String scope, @RequestParam(required = false) String scopeId,
                                                   @RequestParam(required = false) String key,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "50") int size) {
        ConfigScope s = parseScope(scope);
        return ApiResponse.ok(configurationService.history(s, parseScopeId(s, scopeId), key, page, size));
    }

    @Operation(summary = "Overrides stored directly at one scope. Use scopeId 'platform' for PLATFORM.")
    @GetMapping("/{scope}/{scopeId}")
    public ApiResponse<List<ConfigValueDto>> valuesAtScope(@PathVariable String scope, @PathVariable String scopeId) {
        ConfigScope s = parseScope(scope);
        return ApiResponse.ok(configurationService.valuesAtScope(s, parseScopeId(s, scopeId)));
    }

    @Operation(summary = "Set an override. Authorization is checked at the target scope.")
    @PutMapping("/{scope}/{scopeId}/{key}")
    public ApiResponse<ConfigValueDto> set(@PathVariable String scope, @PathVariable String scopeId,
                                           @PathVariable String key, @Valid @RequestBody SetConfigValueRequest request) {
        ConfigScope s = parseScope(scope);
        return ApiResponse.ok(configurationService.setValue(s, parseScopeId(s, scopeId), key, request.value(),
                request.expectedVersion()));
    }

    @Operation(summary = "Remove an override so the inherited value applies again")
    @DeleteMapping("/{scope}/{scopeId}/{key}")
    public ApiResponse<Void> remove(@PathVariable String scope, @PathVariable String scopeId, @PathVariable String key,
                                    @RequestParam(required = false) Long expectedVersion) {
        ConfigScope s = parseScope(scope);
        configurationService.removeValue(s, parseScopeId(s, scopeId), key, expectedVersion);
        return ApiResponse.ok();
    }

    private static ConfigScope parseScope(String value) {
        try {
            return ConfigScope.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_SCOPE", "Unknown scope " + value);
        }
    }

    private static UUID parseScopeId(ConfigScope scope, String value) {
        if (scope == ConfigScope.PLATFORM) {
            return null;
        }
        if (value == null) {
            throw BusinessException.badRequest("SCOPE_ID_REQUIRED", "A scope id is required");
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_SCOPE_ID", "Invalid scope id");
        }
    }
}

package com.finsure.user;

import com.finsure.common.api.ApiResponse;
import com.finsure.configuration.dto.EffectiveConfigDto;
import com.finsure.security.principal.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Current user")
@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
public class MeController {

    private final MeService meService;

    @Operation(summary = "Organizations, companies and stores the user can access (drives the context selector)")
    @GetMapping("/context")
    public ApiResponse<List<MeService.OrgNode>> context() {
        return ApiResponse.ok(meService.contextTree(SecurityUtils.currentUserId()));
    }

    @Operation(summary = "Effective permissions in the requested context (UI hints only; every API re-checks)")
    @GetMapping("/permissions")
    public ApiResponse<MeService.EffectivePermissions> permissions() {
        return ApiResponse.ok(meService.permissions(SecurityUtils.currentUserId()));
    }

    @Operation(summary = "Effective display preferences (currency, time zone, date and number format)")
    @GetMapping("/preferences")
    public ApiResponse<List<EffectiveConfigDto>> preferences() {
        return ApiResponse.ok(meService.preferences(SecurityUtils.currentUserId()));
    }
}

package com.finsure.user;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.dto.EffectiveConfigDto;
import com.finsure.security.principal.FinsurePrincipal;
import com.finsure.security.principal.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "Current user")
@RestController
@RequestMapping("/api/v1/me")
@RequiredArgsConstructor
public class MeController {

    private final MeService meService;
    private final ProfileService profileService;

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

    @Operation(summary = "Subscription state of the selected organization's tenant (banner: ending soon, read-only)")
    @GetMapping("/subscription")
    public ApiResponse<MeService.SubscriptionBanner> subscription() {
        return ApiResponse.ok(meService.subscription(SecurityUtils.currentUserId()));
    }

    @Operation(summary = "Update your name and mobile number")
    @PutMapping("/profile")
    public ApiResponse<Void> updateProfile(@Valid @RequestBody ProfileService.UpdateProfileRequest request) {
        profileService.updateProfile(principal(), request);
        return ApiResponse.ok();
    }

    @Operation(summary = "Change your password. Your other sessions are ended.")
    @PostMapping("/change-password")
    public ApiResponse<Map<String, Integer>> changePassword(@Valid @RequestBody ProfileService.ChangePasswordRequest request) {
        return ApiResponse.ok(Map.of("sessionsEnded", profileService.changePassword(principal(), request)));
    }

    private static FinsurePrincipal principal() {
        return SecurityUtils.currentPrincipal()
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required"));
    }
}

package com.finsure.dashboard;

import com.finsure.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Dashboard")
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @Operation(summary = "Owner dashboard for the selected scope (headers: organization, optional company/store)")
    @GetMapping("/owner")
    @PreAuthorize("@commonAuthorizationService.hasPermission(authentication, 'DASHBOARD_VIEW')")
    public ApiResponse<DashboardService.OwnerDashboard> owner() {
        return ApiResponse.ok(dashboardService.ownerDashboard());
    }
}

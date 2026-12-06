package com.finsure.pharmacy.reports;

import com.finsure.common.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Tag(name = "Dashboard")
@RestController
@RequiredArgsConstructor
public class BusinessDashboardController {

    private final BusinessDashboardService service;

    @Operation(summary = "Sales, stock, dues and pending work for the selected store or consolidated")
    @GetMapping("/api/v1/dashboard/business")
    public ApiResponse<BusinessDashboardService.Dashboard> business(@RequestParam(required = false) UUID storeId) {
        return ApiResponse.ok(service.dashboard(storeId));
    }
}

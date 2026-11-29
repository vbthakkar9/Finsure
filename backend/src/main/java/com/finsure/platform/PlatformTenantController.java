package com.finsure.platform;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.platform.dto.PlatformDtos.CreateTenantRequest;
import com.finsure.platform.dto.PlatformDtos.LimitsRequest;
import com.finsure.platform.dto.PlatformDtos.PaymentInput;
import com.finsure.platform.dto.PlatformDtos.ReasonRequest;
import com.finsure.platform.dto.PlatformDtos.RenameTenantRequest;
import com.finsure.platform.dto.PlatformDtos.RenewRequest;
import com.finsure.platform.dto.PlatformDtos.TenantDetail;
import com.finsure.platform.dto.PlatformDtos.TenantRow;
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

import java.util.UUID;

/** Platform console: tenants and their subscriptions. Platform administrators only. */
@Tag(name = "Platform: tenants")
@RestController
@RequestMapping("/api/v1/platform/tenants")
@RequiredArgsConstructor
public class PlatformTenantController {

    private final PlatformTenantService tenantService;
    private final PlatformSubscriptionService subscriptionService;

    @GetMapping
    public ApiResponse<PageResponse<TenantRow>> list(@RequestParam(required = false) String q,
                                                     @RequestParam(required = false) String status,
                                                     @RequestParam(required = false) String state,
                                                     @RequestParam(required = false) Integer expiringWithinDays,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(tenantService.list(q, status, state, expiringWithinDays, page, size));
    }

    @Operation(summary = "Create a tenant with owner, organization, company, first store and subscription period")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TenantDetail> create(@Valid @RequestBody CreateTenantRequest request) {
        return ApiResponse.ok(tenantService.create(request));
    }

    @GetMapping("/{tenantId}")
    public ApiResponse<TenantDetail> get(@PathVariable UUID tenantId) {
        return ApiResponse.ok(tenantService.get(tenantId));
    }

    @PutMapping("/{tenantId}")
    public ApiResponse<TenantDetail> rename(@PathVariable UUID tenantId, @Valid @RequestBody RenameTenantRequest request) {
        return ApiResponse.ok(tenantService.rename(tenantId, request.name()));
    }

    @PostMapping("/{tenantId}/suspend")
    public ApiResponse<TenantDetail> suspend(@PathVariable UUID tenantId, @Valid @RequestBody(required = false) ReasonRequest request) {
        return ApiResponse.ok(tenantService.setSuspended(tenantId, true, request == null ? null : request.reason()));
    }

    @PostMapping("/{tenantId}/reactivate")
    public ApiResponse<TenantDetail> reactivate(@PathVariable UUID tenantId) {
        return ApiResponse.ok(tenantService.setSuspended(tenantId, false, null));
    }

    @Operation(summary = "Send a new set-password link to an owner who has not set up the account")
    @PostMapping("/{tenantId}/owners/{userId}/setup-link")
    public ApiResponse<Void> resendSetup(@PathVariable UUID tenantId, @PathVariable UUID userId) {
        tenantService.resendOwnerSetup(tenantId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "Renew or change plan: adds a subscription period, optionally with a payment")
    @PostMapping("/{tenantId}/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TenantDetail> renew(@PathVariable UUID tenantId, @Valid @RequestBody RenewRequest request) {
        subscriptionService.renew(tenantId, request);
        return ApiResponse.ok(tenantService.get(tenantId));
    }

    @Operation(summary = "Record a payment for a subscription period (cannot be edited later)")
    @PostMapping("/{tenantId}/subscriptions/{periodId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TenantDetail> recordPayment(@PathVariable UUID tenantId, @PathVariable UUID periodId,
                                                   @Valid @RequestBody PaymentInput request) {
        subscriptionService.recordPayment(tenantId, periodId, request);
        return ApiResponse.ok(tenantService.get(tenantId));
    }

    @Operation(summary = "Per-tenant limit overrides on the current period (null = plan value)")
    @PutMapping("/{tenantId}/limits")
    public ApiResponse<TenantDetail> limits(@PathVariable UUID tenantId, @Valid @RequestBody LimitsRequest request) {
        subscriptionService.setLimits(tenantId, request);
        return ApiResponse.ok(tenantService.get(tenantId));
    }

    @Operation(summary = "Cancel the current period: the tenant becomes read-only")
    @PostMapping("/{tenantId}/subscriptions/cancel")
    public ApiResponse<TenantDetail> cancel(@PathVariable UUID tenantId, @Valid @RequestBody(required = false) ReasonRequest request) {
        subscriptionService.cancel(tenantId, request == null ? null : request.reason());
        return ApiResponse.ok(tenantService.get(tenantId));
    }
}

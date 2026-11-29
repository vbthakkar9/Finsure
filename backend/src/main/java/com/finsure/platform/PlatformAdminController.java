package com.finsure.platform;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.platform.dto.PlatformDtos.AuditRow;
import com.finsure.platform.dto.PlatformDtos.LoginRow;
import com.finsure.platform.dto.PlatformDtos.ModuleOption;
import com.finsure.platform.dto.PlatformDtos.PlanDto;
import com.finsure.platform.dto.PlatformDtos.PlanRequest;
import com.finsure.platform.dto.PlatformDtos.PlatformDashboard;
import com.finsure.platform.dto.PlatformDtos.ReasonRequest;
import com.finsure.platform.dto.PlatformDtos.UserDetail;
import com.finsure.platform.dto.PlatformDtos.UserRow;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Platform console: dashboard, plans, users and audit. Platform administrators only. */
@Tag(name = "Platform: administration")
@RestController
@RequestMapping("/api/v1/platform")
@RequiredArgsConstructor
public class PlatformAdminController {

    private final PlatformInsightService insightService;
    private final PlatformPlanService planService;
    private final PlatformUserService userService;

    @GetMapping("/dashboard")
    public ApiResponse<PlatformDashboard> dashboard() {
        return ApiResponse.ok(insightService.dashboard());
    }

    // ------------------------------------------------------------------ plans

    @GetMapping("/plans")
    public ApiResponse<List<PlanDto>> plans() {
        return ApiResponse.ok(planService.list());
    }

    @GetMapping("/modules")
    public ApiResponse<List<ModuleOption>> modules() {
        return ApiResponse.ok(planService.modules());
    }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PlanDto> createPlan(@Valid @RequestBody PlanRequest request) {
        return ApiResponse.ok(planService.create(request));
    }

    @GetMapping("/plans/{planId}")
    public ApiResponse<PlanDto> plan(@PathVariable UUID planId) {
        return ApiResponse.ok(planService.get(planId));
    }

    @PutMapping("/plans/{planId}")
    public ApiResponse<PlanDto> updatePlan(@PathVariable UUID planId, @Valid @RequestBody PlanRequest request) {
        return ApiResponse.ok(planService.update(planId, request));
    }

    @DeleteMapping("/plans/{planId}")
    public ApiResponse<Void> deletePlan(@PathVariable UUID planId) {
        planService.delete(planId);
        return ApiResponse.ok();
    }

    // ------------------------------------------------------------------ users

    @GetMapping("/users")
    public ApiResponse<PageResponse<UserRow>> users(@RequestParam(required = false) String q,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(required = false) Boolean platformAdmin,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(userService.search(q, status, platformAdmin, page, size));
    }

    @GetMapping("/users/{userId}")
    public ApiResponse<UserDetail> user(@PathVariable UUID userId) {
        return ApiResponse.ok(userService.get(userId));
    }

    @PostMapping("/users/{userId}/lock")
    public ApiResponse<UserDetail> lock(@PathVariable UUID userId, @Valid @RequestBody(required = false) ReasonRequest request) {
        return ApiResponse.ok(userService.setLocked(userId, true, request == null ? null : request.reason()));
    }

    @PostMapping("/users/{userId}/unlock")
    public ApiResponse<UserDetail> unlock(@PathVariable UUID userId) {
        return ApiResponse.ok(userService.setLocked(userId, false, null));
    }

    @PostMapping("/users/{userId}/password-reset")
    public ApiResponse<Void> passwordReset(@PathVariable UUID userId) {
        userService.sendPasswordReset(userId);
        return ApiResponse.ok();
    }

    @PostMapping("/users/{userId}/platform-admin")
    public ApiResponse<UserDetail> grantAdmin(@PathVariable UUID userId) {
        return ApiResponse.ok(userService.setPlatformAdmin(userId, true));
    }

    @DeleteMapping("/users/{userId}/platform-admin")
    public ApiResponse<UserDetail> revokeAdmin(@PathVariable UUID userId) {
        return ApiResponse.ok(userService.setPlatformAdmin(userId, false));
    }

    // ------------------------------------------------------------------ audit

    @GetMapping("/audit")
    public ApiResponse<PageResponse<AuditRow>> audit(@RequestParam(required = false) UUID tenantId,
                                                     @RequestParam(required = false) String category,
                                                     @RequestParam(required = false) String action,
                                                     @RequestParam(required = false) String actor,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(insightService.audit(tenantId, category, action, actor, from, to, page, size));
    }

    @GetMapping("/logins")
    public ApiResponse<PageResponse<LoginRow>> logins(@RequestParam(required = false) String email,
                                                      @RequestParam(required = false) String eventType,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(insightService.logins(email, eventType, from, to, page, size));
    }
}

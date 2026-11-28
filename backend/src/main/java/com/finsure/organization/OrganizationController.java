package com.finsure.organization;

import com.finsure.common.api.ApiResponse;
import com.finsure.organization.dto.OrganizationDtos.CreateOrganizationRequest;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.organization.dto.OrganizationDtos.OrganizationDto;
import com.finsure.organization.dto.OrganizationDtos.UpdateOrganizationRequest;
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

@Tag(name = "Organizations")
@RestController
@RequestMapping("/api/v1/organizations")
@RequiredArgsConstructor
public class OrganizationController {

    private final OrganizationService organizationService;

    @Operation(summary = "Create another organization in the current tenant (ORG_MANAGE, plan limit)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OrganizationDto> create(@Valid @RequestBody CreateOrganizationRequest request) {
        return ApiResponse.ok(organizationService.create(request));
    }

    @GetMapping("/{orgId}")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationPermission(authentication, #orgId, 'ORG_VIEW')")
    public ApiResponse<OrganizationDto> get(@PathVariable UUID orgId) {
        return ApiResponse.ok(organizationService.get(orgId));
    }

    @PutMapping("/{orgId}")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationPermission(authentication, #orgId, 'ORG_MANAGE')")
    public ApiResponse<OrganizationDto> update(@PathVariable UUID orgId, @Valid @RequestBody UpdateOrganizationRequest request) {
        return ApiResponse.ok(organizationService.update(orgId, request));
    }

    @GetMapping("/{orgId}/modules")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationAccess(authentication, #orgId)")
    public ApiResponse<List<ModuleDto>> modules(@PathVariable UUID orgId) {
        return ApiResponse.ok(organizationService.modules(orgId));
    }
}

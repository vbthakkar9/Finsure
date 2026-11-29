package com.finsure.organization;

import com.finsure.common.api.ApiResponse;
import com.finsure.organization.dto.OrganizationDtos.GstRegistrationDto;
import com.finsure.organization.dto.OrganizationDtos.GstRegistrationRequest;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.organization.dto.OrganizationDtos.OrganizationDto;
import com.finsure.organization.dto.OrganizationDtos.ToggleRequest;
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

@Tag(name = "Organization")
@RestController
@RequestMapping("/api/v1/organizations")
@RequiredArgsConstructor
public class OrganizationController {

    private final OrganizationService organizationService;
    private final ModuleService moduleService;

    @GetMapping("/{orgId}")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationPermission(authentication, #orgId, 'ORG_VIEW')")
    public ApiResponse<OrganizationDto> get(@PathVariable UUID orgId) {
        return ApiResponse.ok(organizationService.get(orgId));
    }

    @Operation(summary = "Update the profile and legal identity (name, legal name, PAN, business type, address, invoice terms)")
    @PutMapping("/{orgId}")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationPermission(authentication, #orgId, 'ORG_MANAGE')")
    public ApiResponse<OrganizationDto> update(@PathVariable UUID orgId, @Valid @RequestBody UpdateOrganizationRequest request) {
        return ApiResponse.ok(organizationService.update(orgId, request));
    }

    @Operation(summary = "GST registrations of the organization (one per state)")
    @GetMapping("/{orgId}/gst-registrations")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationAccess(authentication, #orgId)")
    public ApiResponse<List<GstRegistrationDto>> gstRegistrations(@PathVariable UUID orgId) {
        return ApiResponse.ok(organizationService.gstRegistrations(orgId));
    }

    @PostMapping("/{orgId}/gst-registrations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@commonAuthorizationService.hasOrganizationPermission(authentication, #orgId, 'ORG_MANAGE')")
    public ApiResponse<GstRegistrationDto> addGstRegistration(@PathVariable UUID orgId,
                                                              @Valid @RequestBody GstRegistrationRequest request) {
        return ApiResponse.ok(organizationService.addGstRegistration(orgId, request));
    }

    @PostMapping("/{orgId}/gst-registrations/{registrationId}/make-primary")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationPermission(authentication, #orgId, 'ORG_MANAGE')")
    public ApiResponse<GstRegistrationDto> makePrimary(@PathVariable UUID orgId, @PathVariable UUID registrationId) {
        return ApiResponse.ok(organizationService.makePrimary(orgId, registrationId));
    }

    @GetMapping("/{orgId}/modules")
    @PreAuthorize("@commonAuthorizationService.hasOrganizationAccess(authentication, #orgId)")
    public ApiResponse<List<ModuleDto>> modules(@PathVariable UUID orgId) {
        return ApiResponse.ok(moduleService.modules(orgId));
    }

    @Operation(summary = "Enable or disable a module included in the plan (MODULE_MANAGE)")
    @PutMapping("/{orgId}/modules/{code}")
    public ApiResponse<ModuleDto> setModule(@PathVariable UUID orgId, @PathVariable String code,
                                            @Valid @RequestBody ToggleRequest request) {
        return ApiResponse.ok(moduleService.setModule(orgId, code, request.enabled()));
    }
}

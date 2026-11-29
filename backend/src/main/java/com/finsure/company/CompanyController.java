package com.finsure.company;

import com.finsure.common.api.ApiResponse;
import com.finsure.company.dto.CompanyDtos.CompanyDto;
import com.finsure.company.dto.CompanyDtos.CompanySettingsDto;
import com.finsure.company.dto.CompanyDtos.CompanySettingsRequest;
import com.finsure.company.dto.CompanyDtos.CreateCompanyRequest;
import com.finsure.company.dto.CompanyDtos.GstRegistrationDto;
import com.finsure.company.dto.CompanyDtos.GstRegistrationRequest;
import com.finsure.company.dto.CompanyDtos.UpdateCompanyRequest;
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

@Tag(name = "Companies")
@RestController
@RequestMapping("/api/v1/companies")
@RequiredArgsConstructor
public class CompanyController {

    private final CompanyService companyService;

    @Operation(summary = "Companies of the selected organization that the user can access")
    @GetMapping
    public ApiResponse<List<CompanyDto>> list() {
        return ApiResponse.ok(companyService.listAccessible());
    }

    @Operation(summary = "Create a company (organization-level COMPANY_MANAGE)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CompanyDto> create(@Valid @RequestBody CreateCompanyRequest request) {
        return ApiResponse.ok(companyService.create(request));
    }

    @GetMapping("/{companyId}")
    @PreAuthorize("@commonAuthorizationService.hasCompanyPermission(authentication, #companyId, 'COMPANY_VIEW')")
    public ApiResponse<CompanyDto> get(@PathVariable UUID companyId) {
        return ApiResponse.ok(companyService.get(companyId));
    }

    @PutMapping("/{companyId}")
    @PreAuthorize("@commonAuthorizationService.hasCompanyPermission(authentication, #companyId, 'COMPANY_MANAGE')")
    public ApiResponse<CompanyDto> update(@PathVariable UUID companyId, @Valid @RequestBody UpdateCompanyRequest request) {
        return ApiResponse.ok(companyService.update(companyId, request));
    }

    @Operation(summary = "Registered address, contact and invoice terms of the company")
    @GetMapping("/{companyId}/settings")
    @PreAuthorize("@commonAuthorizationService.hasCompanyPermission(authentication, #companyId, 'COMPANY_VIEW')")
    public ApiResponse<CompanySettingsDto> settings(@PathVariable UUID companyId) {
        return ApiResponse.ok(companyService.settings(companyId));
    }

    @PutMapping("/{companyId}/settings")
    @PreAuthorize("@commonAuthorizationService.hasCompanyPermission(authentication, #companyId, 'COMPANY_MANAGE')")
    public ApiResponse<CompanySettingsDto> updateSettings(@PathVariable UUID companyId,
                                                          @Valid @RequestBody CompanySettingsRequest request) {
        return ApiResponse.ok(companyService.updateSettings(companyId, request));
    }

    @GetMapping("/{companyId}/gst-registrations")
    @PreAuthorize("@commonAuthorizationService.hasCompanyPermission(authentication, #companyId, 'COMPANY_VIEW')")
    public ApiResponse<List<GstRegistrationDto>> gstRegistrations(@PathVariable UUID companyId) {
        return ApiResponse.ok(companyService.gstRegistrations(companyId));
    }

    @PostMapping("/{companyId}/gst-registrations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@commonAuthorizationService.hasCompanyPermission(authentication, #companyId, 'COMPANY_MANAGE')")
    public ApiResponse<GstRegistrationDto> addGstRegistration(@PathVariable UUID companyId,
                                                              @Valid @RequestBody GstRegistrationRequest request) {
        return ApiResponse.ok(companyService.addGstRegistration(companyId, request));
    }
}

package com.finsure.organization.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    public static final String BUSINESS_TYPES = "PROPRIETORSHIP|PARTNERSHIP|LLP|PRIVATE_LIMITED|PUBLIC_LIMITED|TRUST|OTHER";

    /** Profile and legal identity of the organization (the business). */
    public record UpdateOrganizationRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 200) String legalName,
            @Pattern(regexp = "^$|^[A-Za-z]{5}[0-9]{4}[A-Za-z]$", message = "must be a valid PAN") String pan,
            @NotNull @Pattern(regexp = "^(" + BUSINESS_TYPES + ")$") String businessType,
            @Email @Size(max = 254) String email,
            @Size(max = 20) String phone,
            @Size(max = 200) String website,
            @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @Size(max = 100) String city,
            @Pattern(regexp = "^$|^[0-9]{2}$") String stateCode,
            @Pattern(regexp = "^$|^[1-9][0-9]{5}$") String pincode,
            @Size(max = 2000) String invoiceTerms,
            @NotNull Long version) {
    }

    public record OrganizationDto(UUID id, String name, String legalName, String pan, String businessType, String status,
                                  UUID ownerUserId, long version, Instant createdAt, String email, String phone,
                                  String website, String addressLine1, String addressLine2, String city, String stateCode,
                                  String pincode, String invoiceTerms) {
    }

    public record GstRegistrationRequest(
            @NotBlank @Size(min = 15, max = 15) String gstin,
            @Size(max = 200) String legalName,
            @Size(max = 200) String tradeName,
            @Pattern(regexp = "^(REGULAR|COMPOSITION)$") String registrationType,
            LocalDate effectiveFrom,
            boolean primary) {
    }

    public record GstRegistrationDto(UUID id, String gstin, String stateCode, String legalName, String tradeName,
                                     String registrationType, LocalDate effectiveFrom, LocalDate effectiveTo,
                                     boolean primary, String status, long storesUsing) {
    }

    /**
     * @param available false = planned module that cannot be enabled yet
     * @param inPlan    included in the tenant's subscription plan
     */
    public record ModuleDto(String code, String name, String description, boolean enabled, boolean available,
                            boolean core, boolean inPlan) {
    }

    public record ToggleRequest(@NotNull Boolean enabled) {
    }
}

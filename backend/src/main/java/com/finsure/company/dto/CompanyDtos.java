package com.finsure.company.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class CompanyDtos {

    private CompanyDtos() {
    }

    public static final String BUSINESS_TYPES = "PROPRIETORSHIP|PARTNERSHIP|LLP|PRIVATE_LIMITED|PUBLIC_LIMITED|TRUST|OTHER";

    public record CreateCompanyRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 200) String legalName,
            @Pattern(regexp = "^$|^[A-Za-z]{5}[0-9]{4}[A-Za-z]$", message = "must be a valid PAN") String pan,
            @Pattern(regexp = "^(" + BUSINESS_TYPES + ")$") String businessType,
            @Size(max = 15) String gstin,
            @Pattern(regexp = "^(REGULAR|COMPOSITION)$") String registrationType) {
    }

    public record UpdateCompanyRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 200) String legalName,
            @Pattern(regexp = "^$|^[A-Za-z]{5}[0-9]{4}[A-Za-z]$", message = "must be a valid PAN") String pan,
            @NotNull @Pattern(regexp = "^(" + BUSINESS_TYPES + ")$") String businessType,
            @NotNull @Pattern(regexp = "^(ACTIVE|INACTIVE)$") String status,
            @NotNull Long version) {
    }

    public record GstRegistrationRequest(
            @NotBlank @Size(min = 15, max = 15) String gstin,
            @Size(max = 200) String legalName,
            @Size(max = 200) String tradeName,
            @Pattern(regexp = "^(REGULAR|COMPOSITION)$") String registrationType,
            LocalDate effectiveFrom,
            boolean primary) {
    }

    public record CompanyDto(UUID id, UUID organizationId, String name, String legalName, String pan,
                             String businessType, String status, long version, Instant createdAt) {
    }

    public record GstRegistrationDto(UUID id, UUID companyId, String gstin, String stateCode, String legalName,
                                     String tradeName, String registrationType, LocalDate effectiveFrom,
                                     LocalDate effectiveTo, boolean primary, String status) {
    }
}

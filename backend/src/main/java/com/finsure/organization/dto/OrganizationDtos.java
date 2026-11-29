package com.finsure.organization.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    public record CreateOrganizationRequest(@NotBlank @Size(max = 200) String name) {
    }

    public record UpdateOrganizationRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 200) String displayName,
            @Email @Size(max = 254) String email,
            @Size(max = 20) String phone,
            @Size(max = 200) String website,
            @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @Size(max = 100) String city,
            @Pattern(regexp = "^$|^[0-9]{2}$") String stateCode,
            @Pattern(regexp = "^$|^[1-9][0-9]{5}$") String pincode,
            @NotNull Long version) {
    }

    public record OrganizationDto(UUID id, String name, String status, UUID ownerUserId, long version, Instant createdAt,
                                  String displayName, String email, String phone, String website, String addressLine1,
                                  String addressLine2, String city, String stateCode, String pincode) {
    }

    /**
     * @param available false = planned module that cannot be enabled yet
     * @param inPlan    included in the tenant's subscription plan
     */
    public record ModuleDto(String code, String name, String description, boolean enabled, boolean available,
                            boolean core, boolean inPlan) {
    }

    /**
     * @param overridden true when the organization set the switch explicitly (false = default applies)
     * @param moduleEnabled the feature's module is enabled (a feature of a disabled module is off)
     */
    public record FeatureDto(String code, String moduleCode, String name, String description, boolean enabled,
                             boolean defaultEnabled, boolean overridden, boolean moduleEnabled) {
    }

    public record ToggleRequest(@NotNull Boolean enabled) {
    }
}

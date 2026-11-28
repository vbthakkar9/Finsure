package com.finsure.onboarding.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Owner self-registration. Only the essentials are required: for a single-store pharmacy,
 * the business name doubles as organization and company name, and a first store is created.
 */
public record RegisterOwnerRequest(
        @NotBlank @Size(max = 150) String fullName,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(max = 128) String password,
        @Pattern(regexp = "^$|^[+0-9 -]{7,20}$", message = "must be a valid phone number") String mobile,
        @NotBlank @Size(max = 200) String businessName,
        @Size(max = 200) String companyName,
        @Size(max = 15) String gstin,
        @Size(max = 200) String storeName,
        @Size(max = 100) String storeCity,
        @Pattern(regexp = "^$|^[0-9]{2}$", message = "must be a 2-digit GST state code") String storeStateCode,
        @Pattern(regexp = "^$|^[1-9][0-9]{5}$", message = "must be a 6-digit PIN code") String storePincode,
        @Size(max = 100) String drugLicenseNumber) {
}

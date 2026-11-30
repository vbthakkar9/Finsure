package com.finsure.pharmacy.supplier.dto;

import com.finsure.pharmacy.common.PartyRules;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class SupplierDtos {

    private SupplierDtos() {
    }

    /**
     * Create (version null) or update (version required). Code is generated when blank; credit
     * days default to the configured purchase.default_credit_days.
     */
    public record SupplierRequest(
            @Pattern(regexp = "^$|^[A-Za-z0-9_-]{1,30}$") String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 150) String contactPerson,
            @Pattern(regexp = PartyRules.MOBILE, message = "must be a 10-digit Indian mobile number") String mobile,
            @Size(max = 20) String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 15) String gstin,
            @Size(max = 10) String pan,
            @Size(max = 100) String drugLicenseNo,
            @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @Size(max = 100) String city,
            @Pattern(regexp = PartyRules.STATE_CODE, message = "must be a 2-digit GST state code") String stateCode,
            @Pattern(regexp = PartyRules.PINCODE, message = "must be a 6-digit PIN code") String pincode,
            @Min(0) @Max(365) Integer creditDays,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal openingBalance,
            @Pattern(regexp = PartyRules.STATUS) String status,
            Long version) {
    }

    public record SupplierDto(UUID id, String code, String name, String contactPerson, String mobile, String phone,
                              String email, String gstin, String pan, String drugLicenseNo, String addressLine1,
                              String addressLine2, String city, String stateCode, String pincode, int creditDays,
                              BigDecimal openingBalance, String status, long version, Instant createdAt) {
    }
}

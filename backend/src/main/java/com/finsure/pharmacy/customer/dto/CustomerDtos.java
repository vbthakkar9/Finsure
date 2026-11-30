package com.finsure.pharmacy.customer.dto;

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

public final class CustomerDtos {

    private CustomerDtos() {
    }

    public static final String TYPES = "^(RETAIL|BUSINESS|INSTITUTION)$";

    /** Create (version null) or update (version required). Code is generated when blank. */
    public record CustomerRequest(
            @Pattern(regexp = "^$|^[A-Za-z0-9_-]{1,30}$") String code,
            @NotBlank @Size(max = 200) String name,
            @Pattern(regexp = TYPES) String customerType,
            @Pattern(regexp = PartyRules.MOBILE, message = "must be a 10-digit Indian mobile number") String mobile,
            @Email @Size(max = 254) String email,
            @Size(max = 15) String gstin,
            @Size(max = 100) String drugLicenseNo,
            @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @Size(max = 100) String city,
            @Pattern(regexp = PartyRules.STATE_CODE, message = "must be a 2-digit GST state code") String stateCode,
            @Pattern(regexp = PartyRules.PINCODE, message = "must be a 6-digit PIN code") String pincode,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal creditLimit,
            @Min(0) @Max(365) Integer creditDays,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal openingBalance,
            @Pattern(regexp = PartyRules.STATUS) String status,
            Long version) {
    }

    public record CustomerDto(UUID id, String code, String name, String customerType, String mobile, String email,
                              String gstin, String drugLicenseNo, String addressLine1, String addressLine2,
                              String city, String stateCode, String pincode, BigDecimal creditLimit, int creditDays,
                              BigDecimal openingBalance, String status, long version, Instant createdAt) {
    }
}

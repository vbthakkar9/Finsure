package com.finsure.store.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class StoreDtos {

    private StoreDtos() {
    }

    public static final String STATE_CODE = "^$|^[0-9]{2}$";
    public static final String PINCODE = "^$|^[1-9][0-9]{5}$";
    public static final String STORE_CODE = "^$|^[A-Za-z0-9_-]{1,30}$";
    public static final String STORE_TYPES = "^(RETAIL|WHOLESALE)$";
    public static final String GST_SCHEMES = "^(REGULAR|COMPOSITION|UNREGISTERED)$";

    /**
     * Store fields shared by create (onboarding, stores API, tenant creation) and update.
     * GST scheme: REGULAR and COMPOSITION need the store's GSTIN (any PAN; its first two digits
     * set the store's state); UNREGISTERED has none. gstLegalName is printed on bills (default:
     * the organization's legal name). When the scheme is omitted, an update keeps the scheme and
     * GSTIN; a create is REGULAR with a GSTIN, else UNREGISTERED.
     */
    public record StoreDetails(
            @NotBlank @Size(max = 200) String name,
            @Pattern(regexp = STORE_CODE, message = "may contain letters, digits, '-' and '_' (max 30)") String code,
            @Pattern(regexp = STORE_TYPES) String storeType,
            @Size(max = 15) String gstin,
            @Size(max = 200) String gstLegalName,
            @Pattern(regexp = GST_SCHEMES) String gstScheme,
            @Size(max = 100) String drugLicenseNumber,
            @Size(max = 20) String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 200) String addressLine1,
            @Size(max = 200) String addressLine2,
            @Size(max = 100) String city,
            @Size(max = 100) String district,
            @Pattern(regexp = STATE_CODE, message = "must be a 2-digit GST state code") String stateCode,
            @Pattern(regexp = PINCODE, message = "must be a 6-digit PIN code") String pincode) {
    }

    public record UpdateStoreRequest(
            @NotNull @Valid StoreDetails store,
            @NotNull @Pattern(regexp = "^(ACTIVE|INACTIVE)$") String status,
            @NotNull Long version) {
    }

    public record StoreDto(UUID id, UUID organizationId, String gstin, String gstLegalName, String gstScheme, String code, String name,
                           String storeType, String drugLicenseNumber, String phone, String email, String addressLine1,
                           String addressLine2, String city, String district, String stateCode, String pincode,
                           String status, long version, Instant createdAt) {
    }

    /** Store profile printed on receipts (not inherited). */
    public record StoreSettingsDto(UUID storeId, String receiptHeader, String receiptFooter, String pharmacistName,
                                   String pharmacistRegistrationNumber, long version) {
    }

    public record StoreSettingsRequest(
            @Size(max = 500) String receiptHeader,
            @Size(max = 500) String receiptFooter,
            @Size(max = 150) String pharmacistName,
            @Size(max = 100) String pharmacistRegistrationNumber,
            @NotNull Long version) {
    }
}

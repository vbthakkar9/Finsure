package com.finsure.pharmacy.catalog.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/** Product setup: units, GST tax categories, product categories and manufacturers. */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    public static final String STATUS = "^(ACTIVE|INACTIVE)$";
    public static final String SHORT_CODE = "^[A-Za-z0-9_]{1,20}$";
    public static final String TAX_TYPES = "^(TAXABLE|NIL_RATED|EXEMPT|NON_GST)$";

    // ------------------------------------------------------------ units

    public record UnitDto(UUID id, String code, String name, String status, long version) {
    }

    /** Create (version null) or update (version required). Status defaults to ACTIVE on create. */
    public record UnitRequest(
            @NotBlank @Pattern(regexp = SHORT_CODE, message = "letters, digits and '_' (max 20)") String code,
            @NotBlank @Size(max = 100) String name,
            @Pattern(regexp = STATUS) String status,
            Long version) {
    }

    // ------------------------------------------------------------ tax categories

    /** CGST and SGST apply within a state (half the rate each), IGST between states. */
    public record TaxCategoryDto(UUID id, String code, String name, String taxType, BigDecimal gstRate,
                                 BigDecimal cgstRate, BigDecimal sgstRate, BigDecimal igstRate, BigDecimal cessRate,
                                 String status, long version) {
    }

    public record TaxCategoryRequest(
            @NotBlank @Pattern(regexp = SHORT_CODE, message = "letters, digits and '_' (max 20)") String code,
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Pattern(regexp = TAX_TYPES) String taxType,
            @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal gstRate,
            @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal cessRate,
            @Pattern(regexp = STATUS) String status,
            Long version) {
    }

    // ------------------------------------------------------------ product categories

    public record CategoryDto(UUID id, UUID parentId, String parentName, String name, String status, long version) {
    }

    public record CategoryRequest(
            UUID parentId,
            @NotBlank @Size(max = 100) String name,
            @Pattern(regexp = STATUS) String status,
            Long version) {
    }

    // ------------------------------------------------------------ manufacturers

    public record ManufacturerDto(UUID id, String name, String shortName, String status, long version) {
    }

    public record ManufacturerRequest(
            @NotBlank @Size(max = 200) String name,
            @Size(max = 50) String shortName,
            @Pattern(regexp = STATUS) String status,
            Long version) {
    }
}

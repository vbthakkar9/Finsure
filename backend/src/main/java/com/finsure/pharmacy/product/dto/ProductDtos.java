package com.finsure.pharmacy.product.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ProductDtos {

    private ProductDtos() {
    }

    public static final String CODE = "^$|^[A-Za-z0-9_-]{1,30}$";
    public static final String HSN = "^[0-9]{4}([0-9]{2}){0,2}$";
    public static final String PRODUCT_TYPES =
            "^(MEDICINE|OTC|SURGICAL|COSMETIC|NUTRITION|AYURVEDIC|HOMEOPATHIC|DEVICE|GENERAL)$";
    public static final String DOSAGE_FORMS = "^$|^(TABLET|CAPSULE|SYRUP|SUSPENSION|INJECTION|OINTMENT|CREAM|GEL|DROPS|"
            + "INHALER|POWDER|SOLUTION|SPRAY|LOTION|SUPPOSITORY|PATCH|OTHER)$";
    public static final String SCHEDULES = "^(NONE|G|H|H1|X|NARCOTIC)$";
    public static final String STATUS = "^(ACTIVE|INACTIVE)$";

    /**
     * Create (version null) or update (version required) a catalogue product. Prices are per
     * pack. A barcode may be given on create; more are added through the barcode endpoints.
     */
    public record ProductRequest(
            @Pattern(regexp = CODE, message = "may contain letters, digits, '-' and '_' (max 30)") String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 300) String genericName,
            @Size(max = 1000) String composition,
            UUID manufacturerId,
            UUID categoryId,
            @NotBlank @Pattern(regexp = PRODUCT_TYPES) String productType,
            @Pattern(regexp = DOSAGE_FORMS) String dosageForm,
            @Size(max = 100) String strength,
            @NotNull UUID packUnitId,
            @NotNull UUID baseUnitId,
            @NotNull @Min(1) @Max(100000) Integer unitsPerPack,
            boolean allowLooseSale,
            @NotBlank @Pattern(regexp = HSN, message = "must be 4, 6 or 8 digits") String hsnCode,
            @NotNull UUID taxCategoryId,
            @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal mrp,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal purchasePrice,
            @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal sellingPrice,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal ptr,
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal pts,
            @NotBlank @Pattern(regexp = SCHEDULES) String schedule,
            boolean prescriptionRequired,
            @Pattern(regexp = STATUS) String status,
            @Size(max = 64) String barcode,
            Long version) {
    }

    /** The selected store's view of a product (null at organization level). */
    public record StoreValues(UUID storeId, BigDecimal sellingPrice, boolean priceOverridden, boolean activeInStore,
                              boolean sellable, BigDecimal minStock, BigDecimal reorderLevel,
                              BigDecimal reorderQuantity, String shelfLocation) {
    }

    public record BarcodeDto(UUID id, String barcode, String barcodeType, boolean primary, Instant createdAt) {
    }

    public record ProductDto(UUID id, String code, String name, String genericName, String composition,
                             UUID manufacturerId, String manufacturerName, UUID categoryId, String categoryName,
                             String productType, String dosageForm, String strength,
                             UUID packUnitId, String packUnitCode, UUID baseUnitId, String baseUnitCode,
                             int unitsPerPack, boolean allowLooseSale, String hsnCode,
                             UUID taxCategoryId, String taxCategoryName, BigDecimal gstRate,
                             BigDecimal mrp, BigDecimal purchasePrice, BigDecimal sellingPrice, BigDecimal ptr,
                             BigDecimal pts, String schedule, boolean prescriptionRequired, String status,
                             List<BarcodeDto> barcodes, StoreValues store, long version, Instant createdAt,
                             Instant updatedAt) {
    }

    /** Row of the product list; price and sellable reflect the selected store when there is one. */
    public record ProductListItem(UUID id, String code, String name, String strength, String genericName,
                                  String manufacturerName, String categoryName, String packUnitCode,
                                  int unitsPerPack, BigDecimal mrp, BigDecimal sellingPrice, BigDecimal price,
                                  boolean priceOverridden, BigDecimal gstRate, String schedule,
                                  boolean prescriptionRequired, String primaryBarcode, String status,
                                  boolean sellable) {
    }

    public record SimilarProduct(UUID id, String code, String name, String strength, String manufacturerName,
                                 String status) {
    }

    public record BarcodeRequest(@NotBlank @Size(max = 64) String barcode) {
    }

    /** One store's settings of a product, as listed on the product page. */
    public record StoreSettingDto(UUID storeId, String storeCode, String storeName, boolean overridden,
                                  BigDecimal sellingPrice, BigDecimal effectivePrice, BigDecimal minStock,
                                  BigDecimal reorderLevel, BigDecimal reorderQuantity, boolean active,
                                  String shelfLocation, Long version, boolean canManage) {
    }

    /** Store overrides; null fields inherit the catalogue value. Version is null for the first save. */
    public record StoreSettingRequest(
            @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal sellingPrice,
            @DecimalMin("0") @Digits(integer = 15, fraction = 3) BigDecimal minStock,
            @DecimalMin("0") @Digits(integer = 15, fraction = 3) BigDecimal reorderLevel,
            @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 3) BigDecimal reorderQuantity,
            boolean active,
            @Size(max = 50) String shelfLocation,
            Long version) {
    }

    public record HistoryEntry(UUID id, String action, String actorName, UUID storeId, String storeName,
                               Instant at, JsonNode before, JsonNode after, JsonNode details) {
    }
}

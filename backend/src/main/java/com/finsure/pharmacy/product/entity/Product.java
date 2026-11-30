package com.finsure.pharmacy.product.entity;

import com.finsure.pharmacy.common.OrganizationOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Product of the organization's shared catalogue. Prices are per pack; stores override the
 * selling price and availability in {@link StoreProductSetting}.
 */
@Getter
@Setter
@Entity
@Table(name = "products")
public class Product extends OrganizationOwnedEntity {

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "generic_name", length = 300)
    private String genericName;

    @Column(name = "composition", length = 1000)
    private String composition;

    @Column(name = "manufacturer_id")
    private UUID manufacturerId;

    @Column(name = "category_id")
    private UUID categoryId;

    @Column(name = "product_type", nullable = false, length = 20)
    private String productType = "MEDICINE";

    @Column(name = "dosage_form", length = 20)
    private String dosageForm;

    @Column(name = "strength", length = 100)
    private String strength;

    @Column(name = "pack_unit_id", nullable = false)
    private UUID packUnitId;

    @Column(name = "base_unit_id", nullable = false)
    private UUID baseUnitId;

    @Column(name = "units_per_pack", nullable = false)
    private int unitsPerPack = 1;

    @Column(name = "allow_loose_sale", nullable = false)
    private boolean allowLooseSale;

    @Column(name = "hsn_code", nullable = false, length = 8)
    private String hsnCode;

    @Column(name = "tax_category_id", nullable = false)
    private UUID taxCategoryId;

    @Column(name = "mrp", nullable = false, precision = 18, scale = 2)
    private BigDecimal mrp;

    @Column(name = "purchase_price", precision = 18, scale = 2)
    private BigDecimal purchasePrice;

    @Column(name = "selling_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal sellingPrice;

    @Column(name = "ptr", precision = 18, scale = 2)
    private BigDecimal ptr;

    @Column(name = "pts", precision = 18, scale = 2)
    private BigDecimal pts;

    @Column(name = "schedule", nullable = false, length = 10)
    private String schedule = "NONE";

    @Column(name = "prescription_required", nullable = false)
    private boolean prescriptionRequired;
}

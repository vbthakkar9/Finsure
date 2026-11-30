package com.finsure.pharmacy.product.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

/** A store's overrides of one catalogue product. Null values inherit the catalogue value. */
@Getter
@Setter
@Entity
@Table(name = "store_product_settings")
public class StoreProductSetting extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "selling_price", precision = 18, scale = 2)
    private BigDecimal sellingPrice;

    @Column(name = "min_stock", precision = 18, scale = 3)
    private BigDecimal minStock;

    @Column(name = "reorder_level", precision = 18, scale = 3)
    private BigDecimal reorderLevel;

    @Column(name = "reorder_quantity", precision = 18, scale = 3)
    private BigDecimal reorderQuantity;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "shelf_location", length = 50)
    private String shelfLocation;
}

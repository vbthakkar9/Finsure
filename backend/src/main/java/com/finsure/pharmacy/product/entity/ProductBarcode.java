package com.finsure.pharmacy.product.entity;

import com.finsure.common.entity.CreatedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** A barcode of a product, unique within the organization. */
@Getter
@Setter
@Entity
@Table(name = "product_barcodes")
public class ProductBarcode extends CreatedEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "barcode", nullable = false, length = 64, updatable = false)
    private String barcode;

    @Column(name = "barcode_type", nullable = false, length = 20, updatable = false)
    private String barcodeType;

    @Column(name = "is_primary", nullable = false)
    private boolean primary;
}

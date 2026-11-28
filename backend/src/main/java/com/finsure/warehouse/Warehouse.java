package com.finsure.warehouse;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Optional stock location under a store. Only used when the store has warehouses enabled. */
@Getter
@Setter
@Entity
@Table(name = "warehouses")
public class Warehouse extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "address_line1", length = 200)
    private String addressLine1;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "is_default", nullable = false)
    private boolean defaultWarehouse;

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";
}

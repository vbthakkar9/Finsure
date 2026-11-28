package com.finsure.store.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Store profile printed on receipts. */
@Getter
@Setter
@Entity
@Table(name = "store_settings")
public class StoreSettings extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "receipt_header")
    private String receiptHeader;

    @Column(name = "receipt_footer")
    private String receiptFooter;

    @Column(name = "pharmacist_name", length = 150)
    private String pharmacistName;

    @Column(name = "pharmacist_registration_number", length = 100)
    private String pharmacistRegistrationNumber;
}

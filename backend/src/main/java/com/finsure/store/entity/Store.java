package com.finsure.store.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * Pharmacy store (point of sale). When warehouse support is disabled, the store itself is
 * the stock location. Enabling it adds warehouse stock locations under the store.
 */
@Getter
@Setter
@Entity
@Table(name = "stores")
public class Store extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "gst_registration_id")
    private UUID gstRegistrationId;

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "store_type", nullable = false, length = 30)
    private String storeType = "RETAIL";

    @Column(name = "drug_license_number", length = 100)
    private String drugLicenseNumber;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "email", length = 254)
    private String email;

    @Column(name = "address_line1", length = 200)
    private String addressLine1;

    @Column(name = "address_line2", length = 200)
    private String addressLine2;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "district", length = 100)
    private String district;

    @Column(name = "state_code", length = 2)
    private String stateCode;

    @Column(name = "pincode", length = 6)
    private String pincode;

    @Column(name = "country_code", nullable = false, length = 2)
    private String countryCode = "IN";

    @Column(name = "warehouse_enabled", nullable = false)
    private boolean warehouseEnabled;

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";
}

package com.finsure.store.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * Pharmacy store: point of sale and stock location. It belongs to the organization and uses
 * the organization's GST registration of its state.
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

    /** GSTIN the store bills under (any PAN). Null for an UNREGISTERED store. */
    @Column(name = "gstin", length = 15)
    private String gstin;

    /** Legal name of the GSTIN holder, printed on bills. Null = the organization's legal name. */
    @Column(name = "gst_legal_name", length = 200)
    private String gstLegalName;

    /** REGULAR, COMPOSITION or UNREGISTERED: decides whether bills charge GST and how they are titled. */
    @Column(name = "gst_scheme", nullable = false, length = 20)
    private String gstScheme = "REGULAR";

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

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";
}

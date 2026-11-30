package com.finsure.pharmacy.common;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** Fields shared by customers and suppliers: identity, contact, GSTIN, address and credit terms. */
@Getter
@Setter
@MappedSuperclass
public abstract class PartyEntity extends OrganizationOwnedEntity {

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "mobile", length = 10)
    private String mobile;

    @Column(name = "email", length = 254)
    private String email;

    @Column(name = "gstin", length = 15)
    private String gstin;

    @Column(name = "drug_license_no", length = 100)
    private String drugLicenseNo;

    @Column(name = "address_line1", length = 200)
    private String addressLine1;

    @Column(name = "address_line2", length = 200)
    private String addressLine2;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "state_code", length = 2)
    private String stateCode;

    @Column(name = "pincode", length = 6)
    private String pincode;

    @Column(name = "credit_days", nullable = false)
    private int creditDays;

    /** Customer: amount receivable; supplier: amount payable. Posted by the accounting phase. */
    @Column(name = "opening_balance", nullable = false, precision = 18, scale = 2)
    private BigDecimal openingBalance = BigDecimal.ZERO;
}

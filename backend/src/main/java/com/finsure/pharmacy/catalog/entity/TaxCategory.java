package com.finsure.pharmacy.catalog.entity;

import com.finsure.pharmacy.common.OrganizationOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** GST tax category: CGST and SGST are half of the GST rate each, IGST equals it. */
@Getter
@Setter
@Entity
@Table(name = "tax_categories")
public class TaxCategory extends OrganizationOwnedEntity {

    @Column(name = "code", nullable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "tax_type", nullable = false, length = 20)
    private String taxType;

    @Column(name = "gst_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal gstRate = BigDecimal.ZERO;

    @Column(name = "cess_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal cessRate = BigDecimal.ZERO;
}

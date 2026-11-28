package com.finsure.company.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

/** One GST registration (GSTIN) of a company. Registrations are kept independent of each other. */
@Getter
@Setter
@Entity
@Table(name = "company_gst_registrations")
public class CompanyGstRegistration extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "gstin", nullable = false, length = 15, updatable = false)
    private String gstin;

    @Column(name = "state_code", nullable = false, length = 2, updatable = false)
    private String stateCode;

    @Column(name = "legal_name", length = 200)
    private String legalName;

    @Column(name = "trade_name", length = 200)
    private String tradeName;

    @Column(name = "registration_type", nullable = false, length = 20)
    private String registrationType = "REGULAR";

    @Column(name = "effective_from")
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "is_primary", nullable = false)
    private boolean primary;

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";
}

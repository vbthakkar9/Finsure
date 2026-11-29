package com.finsure.organization.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

/** A GST registration (GSTIN) of the organization. Same PAN, at most one active registration per state. */
@Getter
@Setter
@Entity
@Table(name = "organization_gst_registrations")
public class OrganizationGstRegistration extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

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

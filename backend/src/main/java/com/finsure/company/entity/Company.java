package com.finsure.company.entity;

import com.finsure.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Legal entity (PAN holder) inside an organization. */
@Getter
@Setter
@Entity
@Table(name = "companies")
public class Company extends AuditableEntity {

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "legal_name", length = 200)
    private String legalName;

    @Column(name = "pan", length = 10)
    private String pan;

    @Column(name = "business_type", nullable = false, length = 30)
    private String businessType = "PROPRIETORSHIP";

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";
}
